// data/DesktopWorkspaces.kt — 桌面端工作区在手机侧的目录解析与切换。
//
// 为什么单独一个文件:`AgentInstances.kt` 的实例目录每 1.2s 被轮询一次
// (AgentSessionScreen 的 awaitInstanceOnline),桌面端那边的清单要走网络 —
// 不加缓存会把实例栏拖垮。所以目录解析在这里做,并带 TTL 缓存。
package io.github.hotmanxp.lanagent.data

import android.content.Context
import io.github.hotmanxp.lanagent.model.DesktopHost
import io.github.hotmanxp.lanagent.model.DesktopWorkspace
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** 目录缓存有效期(毫秒)。实例目录 1.2s 一轮,15s 足够新鲜又不至于打爆网络。 */
private const val DESKTOP_CACHE_TTL_MS = 15_000L

/** 激活后等目标工作区 listen 出来的上限(毫秒)。 */
private const val DESKTOP_READY_TIMEOUT_MS = 20_000L

/**
 * 一条「桌面端工作区」条目 —— 手机侧的目录项。
 *
 * [baseUrl] 是**客户端可达**的地址:主机名取自登记的入口地址,端口取自工作区
 * 自己。工作区还没起过进程时 [DesktopWorkspace.port] 是 0(桌面端在首次激活
 * 时才分配端口),此时 [baseUrl] 为空串 —— 要先 activate 才知道地址。
 */
data class DesktopWorkspaceEntry(
    val hostId: String,
    val hostName: String,
    /** 登记的入口地址(发 activate 请求要用它)。 */
    val hostBaseUrl: String,
    val workspace: DesktopWorkspace,
    /** 客户端可达的 baseUrl;端口未知时是空串。 */
    val baseUrl: String,
    /** 桌面机这一轮有没有应答。离线时清单是上一次的缓存。 */
    val online: Boolean,
)

/**
 * 由入口地址与工作区端口推出客户端可达的 baseUrl。
 *
 * 主机名用**入口地址里的那个**(可能是 IP,也可能是 mDNS 名)—— 桌面端把
 * activate 的返回地址按请求 Host 头拼,原样还回来手机才认得。
 *
 * 端口为 0(桌面端还没给这个工作区分配端口)时返回空串。
 */
fun desktopWorkspaceBaseUrl(hostBaseUrl: String, port: Int): String {
    if (port <= 0) return ""
    val normalized = normalizeDesktopUrl(hostBaseUrl)
    if (normalized.isEmpty()) return ""
    return try {
        val url = java.net.URL(normalized)
        var host = url.host
        if (host.isBlank()) return ""
        // IPv6 的 host 带方括号;java.net.URL 对裸 IPv6 会去掉,补回去。
        if (host.contains(':') && !host.startsWith("[")) host = "[$host]"
        "${url.protocol}://$host:$port"
    } catch (_: Exception) {
        ""
    }
}

private data class CacheEntry(
    val at: Long,
    val entries: List<DesktopWorkspaceEntry>,
)

private val cache = ConcurrentHashMap<String, CacheEntry>()
private val hostMutexes = ConcurrentHashMap<String, Mutex>()

private fun cacheKey(host: DesktopHost): String = "${host.id}|${host.baseUrl}"

/**
 * 让某台桌面机的目录缓存失效。
 *
 * activate 后工作区的 `running` / `port` 变了(没在跑的工作区被拉起来、端口
 * 可能被重新分配),缓存里那份旧快照就不能再用 —— 否则进入会话时 bootstrap
 * 会把刚 activate 确认可达的 active 降级成离线(线上表现:「新建会话」按钮
 * 置灰)。这里只删缓存条目,下一次解析会重新问桌面端。
 *
 * 缓存 key 形如 `<hostId>|<hostBaseUrl>`;hostBaseUrl 里不会含 '|',按后缀匹配。
 */
fun invalidateDesktopWorkspaces(hostBaseUrl: String) {
    cache.keys.removeIf { it.substringAfterLast('|') == hostBaseUrl }
}

/**
 * 解析全部登记桌面机的工作区目录。
 *
 * 桌面机离线时**保留上一次的清单**(online=false)而不是清空 —— 桌面端重启
 * 期间 App 不该把用户的桌面端列表弄没。
 *
 * @param forceRefresh - 忽略缓存(用户手动刷新时用)。
 */
suspend fun Context.resolveDesktopWorkspaces(
    forceRefresh: Boolean = false,
): List<DesktopWorkspaceEntry> {
    val hosts = runCatching { desktopHostsFlow().first() }.getOrDefault(emptyList())
    if (hosts.isEmpty()) return emptyList()
    return coroutineScope {
        hosts.map { host -> async { resolveHostWorkspaces(host, forceRefresh) } }
            .awaitAll()
            .flatten()
    }
}

private suspend fun resolveHostWorkspaces(
    host: DesktopHost,
    forceRefresh: Boolean,
): List<DesktopWorkspaceEntry> {
    val key = cacheKey(host)
    val now = System.currentTimeMillis()
    val cached = cache[key]
    if (!forceRefresh && cached != null && now - cached.at < DESKTOP_CACHE_TTL_MS) {
        return cached.entries
    }
    // 同一台桌面机的并发解析串行化 —— 实例目录 1.2s 一轮,不去重会打出
    // 一串重复请求。
    val mutex = hostMutexes.getOrPut(key) { Mutex() }
    return mutex.withLock {
        val again = cache[key]
        val at = System.currentTimeMillis()
        if (!forceRefresh && again != null && at - again.at < DESKTOP_CACHE_TTL_MS) {
            return@withLock again.entries
        }
        val entries = runCatching {
            DesktopApi(host.baseUrl).listWorkspaces().workspaces.map { workspace ->
                DesktopWorkspaceEntry(
                    hostId = host.id,
                    hostName = host.name,
                    hostBaseUrl = host.baseUrl,
                    workspace = workspace,
                    baseUrl = desktopWorkspaceBaseUrl(host.baseUrl, workspace.port),
                    online = true,
                )
            }
        }.getOrElse {
            // 桌面机没应答:保留上一次的清单,只把在线标记抹掉。
            (again?.entries ?: emptyList()).map { it.copy(online = false) }
        }
        cache[key] = CacheEntry(at = System.currentTimeMillis(), entries = entries)
        entries
    }
}

/**
 * 切到某个桌面工作区,返回**客户端可达的 baseUrl**。
 *
 * 桌面端会保证那个工作区的 zai 进程起来(没在跑就现起),并返回客户端可达
 * 的地址。**以返回的 url 为准** —— 桌面端在端口冲突时会重新分配端口
 * (workspace-manager 的 reassignPort),清单里的 port 只用于展示。
 *
 * @param entry - 目标工作区条目。
 * @return 可达的 baseUrl;失败抛异常(调用方弹错误原文)。
 */
suspend fun activateDesktopWorkspace(entry: DesktopWorkspaceEntry): String {
    val url = activateAndAwait(entry.hostBaseUrl, entry.workspace.id, entry.baseUrl)
    invalidateDesktopWorkspaces(entry.hostBaseUrl)
    return url
}

/**
 * 切到某个桌面工作区(只知道出处时用这个 —— 实例目录里存的是
 * [DesktopWorkspaceRef],不带 baseUrl)。
 */
suspend fun activateDesktopWorkspaceByRef(ref: DesktopWorkspaceRef): String {
    val url = activateAndAwait(ref.hostBaseUrl, ref.workspaceId, "")
    invalidateDesktopWorkspaces(ref.hostBaseUrl)
    return url
}

private suspend fun activateAndAwait(
    hostBaseUrl: String,
    workspaceId: String,
    fallbackBaseUrl: String,
): String {
    val activation = DesktopApi(hostBaseUrl).activateWorkspace(workspaceId)
    val url = activation.url.ifBlank { fallbackBaseUrl }
    if (url.isBlank()) {
        throw java.io.IOException("桌面端没有返回可用的地址")
    }
    // 等目标工作区真的 listen 出来 —— activate 返回时进程可能还在启动。
    if (!awaitDesktopReady(url)) {
        throw java.io.IOException("桌面端的工作区没有在预期时间内就绪")
    }
    return url
}

/**
 * 等某个地址上的 zai 应答。
 *
 * 判据:打 `/api/health`,拿到任何 HTTP 响应就算就绪(404 也算 —— 端口在听)。
 */
private suspend fun awaitDesktopReady(baseUrl: String): Boolean {
    val api = DesktopApi(baseUrl)
    val deadline = System.currentTimeMillis() + DESKTOP_READY_TIMEOUT_MS
    while (System.currentTimeMillis() < deadline) {
        if (api.probe()) return true
        delay(500)
    }
    return false
}

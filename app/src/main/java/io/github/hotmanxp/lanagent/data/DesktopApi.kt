// data/DesktopApi.kt — 桌面端控制面的 HTTP 客户端。
//
// 桌面壳把这两个端点挂在**每一个**工作区的 zai 上(每个 zai 子进程都带
// 桥的环境变量),所以只要拿到桌面机上一个可达的工作区地址,就能列它的
// 全部工作区、并切过去:
//
//   GET  /api/desktop/workspaces              → 清单
//   POST /api/desktop/workspaces/:id/activate → 切(必要时把工作区拉起来)
//
// 端点定义在 opencc-web `packages/zai/src/server/routes/desktop.ts`。
package io.github.hotmanxp.lanagent.data

import io.github.hotmanxp.lanagent.model.DesktopActivation
import io.github.hotmanxp.lanagent.model.DesktopWorkspaceList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * 归一化桌面机地址:trim、补 scheme、去尾斜杠。
 *
 * 用户常直接输 `192.168.101.61:9303` —— 补成 http URL。已有 scheme 的原样
 * 保留(非 http(s) 由 [isDesktopUrlValid] 拒绝,不给它补前缀把它「洗白」成
 * 一个看似合法的地址)。
 */
fun normalizeDesktopUrl(raw: String): String {
    val value = raw.trim().replace(Regex("/+$"), "")
    if (value.isEmpty()) return ""
    if (Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(value)) return value
    if (Regex("^https?:$", RegexOption.IGNORE_CASE).matches(value)) return value
    return "http://$value"
}

/**
 * 校验桌面机地址:必须 http/https + 带主机 + 端口是数字。
 *
 * 地址会被拿去拼 API 路径,格住协议就是格住注入面。
 */
fun isDesktopUrlValid(raw: String): Boolean {
    val normalized = normalizeDesktopUrl(raw)
    if (normalized.isEmpty()) return false
    return try {
        val url = java.net.URL(normalized)
        val okScheme = url.protocol == "http" || url.protocol == "https"
        val okHost = url.host.isNotBlank()
        val okPort = url.port == -1 || url.port > 0
        okScheme && okHost && okPort
    } catch (_: Exception) {
        false
    }
}

/**
 * 桌面端控制面客户端。
 *
 * [baseUrl] 是桌面机上某一个工作区的 zai 地址(`http://host:port`)。
 */
class DesktopApi(private val baseUrl: String) {

    /**
     * 列工作区用普通 client:桌面端那边是本地内存 + 一次桥转发,毫秒级。
     */
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    /**
     * 激活用单独 client:桌面端会**真的把目标工作区的 zai 进程拉起来**
     * (冷启动要好几秒,走的是 Node 启动 + 插件加载),10s 读超时会在服务端
     * 还没起来时就报失败。放宽到 45s —— 跟 InstancesApi 的 actionClient 同款。
     */
    private val actionClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    private fun urlFor(path: String): String {
        val base = baseUrl.trimEnd('/')
        val normalized = if (path.startsWith("/")) path else "/$path"
        return "$base$normalized"
    }

    private fun parseErrorBody(body: String): String =
        runCatching {
            val obj = json.parseToJsonElement(body) as? JsonObject
            (obj?.get("error") as? kotlinx.serialization.json.JsonPrimitive)?.content
        }.getOrNull() ?: body.take(200)

    private suspend inline fun <reified T> execute(req: Request, http: OkHttpClient = client): T =
        withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw HttpException(resp.code, parseErrorBody(resp.peekBody(2048).string()))
                }
                val raw = resp.body?.string().orEmpty()
                if (raw.isBlank()) {
                    @Suppress("UNCHECKED_CAST")
                    return@use Unit as T
                }
                json.decodeFromString<T>(raw)
            }
        }

    /** 桌面端的工作区清单。 */
    suspend fun listWorkspaces(): DesktopWorkspaceList =
        execute(Request.Builder().url(urlFor("/api/desktop/workspaces")).get().build())

    /**
     * 切到某个工作区:桌面端保证那个工作区的进程起来,并返回**客户端自己
     * 可达**的地址(桌面端用请求 Host 头里的主机名 + 目标端口拼的)。
     */
    suspend fun activateWorkspace(id: String): DesktopActivation {
        val req = Request.Builder()
            .url(urlFor("/api/desktop/workspaces/${java.net.URLEncoder.encode(id, "UTF-8")}/activate"))
            .post(EMPTY_BODY)
            .build()
        return execute(req, actionClient)
    }

    /**
     * 探活:桌面端通不通。
     *
     * 判据很松 —— 拿到任何 HTTP 响应就算在线(含 404)。这里问的是「这台
     * 机器上那个 zai 还在跑吗」,不是「某个路由能打开吗」。
     */
    suspend fun probe(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            client.newCall(
                Request.Builder().url(urlFor("/api/health")).get().build()
            ).execute().use { resp -> resp.code in 100..599 }
        }.getOrDefault(false)
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val EMPTY_BODY = "{}".toRequestBody(JSON)
    }
}

// data/DesktopAgentInstanceTest.kt — 桌面工作区 → 实例目录条目的映射
//
// 这条映射决定了「桌面工作区在手机的实例选择面板里长什么样、点了会发生
// 什么」:
//   - running 的工作区 → 在线,baseUrl 直接可用;
//   - 没在跑的 → 离线(进程还没起),但**仍然要列出来** —— 点了会让桌面端
//     把它拉起来;
//   - 桌面端没给端口(工作区从没起过进程)→ baseUrl 为空,点之前必须先
//     activate 拿地址。
package io.github.hotmanxp.lanagent.data

import io.github.hotmanxp.lanagent.model.DesktopWorkspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopAgentInstanceTest {

    private fun entry(
        port: Int = 9305,
        running: Boolean = true,
        online: Boolean = true,
        customName: String? = null,
        name: String = "code",
        cwd: String = "/Users/ethan/code",
    ) = DesktopWorkspaceEntry(
        hostId = "host-1",
        hostName = "Mac mini",
        hostBaseUrl = "http://192.168.101.61:9303",
        workspace = DesktopWorkspace(
            id = "ws_1",
            name = name,
            customName = customName,
            cwd = cwd,
            port = port,
            running = running,
        ),
        baseUrl = desktopWorkspaceBaseUrl("http://192.168.101.61:9303", port),
        online = online,
    )

    @Test
    fun `运行中的工作区在线且地址可直接用`() {
        val inst = entry().toAgentInstance()
        assertTrue(inst.online)
        assertEquals("http://192.168.101.61:9305", inst.baseUrl)
        assertEquals("desktop:host-1:ws_1", inst.id)
    }

    @Test
    fun `没在跑的工作区列为离线但仍出现在目录里`() {
        val inst = entry(running = false).toAgentInstance()
        assertFalse(inst.online)
        // 没在跑 → 点击会走 activate 分支,不能因为 offline 就被过滤掉。
        assertNotNull(inst.desktop)
    }

    @Test
    fun `桌面端没给端口时没有地址`() {
        val inst = entry(port = 0, running = false).toAgentInstance()
        assertEquals("", inst.baseUrl)
        assertFalse(inst.online)
        assertNotNull(inst.desktop)
    }

    @Test
    fun `桌面机离线时整列离线`() {
        val inst = entry(online = false).toAgentInstance()
        assertFalse(inst.online)
    }

    @Test
    fun `桌面工作区不能重启(没有 supervisor 的 restart 端点)`() {
        // 生命周期归桌面壳管 —— 手机上重启不了它,别给用户一个必失败的按钮。
        assertFalse(entry().toAgentInstance().canRestart())
    }

    @Test
    fun `显示名优先用别名`() {
        assertEquals("支付中台", entry(customName = "支付中台").toAgentInstance().name)
    }

    @Test
    fun `没有别名时用工作区名`() {
        assertEquals("code", entry().toAgentInstance().name)
    }

    @Test
    fun `工作区名与别名都空时用文件夹名`() {
        val inst = entry(name = "", cwd = "/Users/ethan/code/opencc-web").toAgentInstance()
        assertEquals("opencc-web", inst.name)
    }

    @Test
    fun `桌面出处记着是哪台机器的哪个工作区`() {
        val ref = entry().toAgentInstance().desktop
        assertNotNull(ref)
        assertEquals("host-1", ref!!.hostId)
        assertEquals("ws_1", ref.workspaceId)
        // activate 请求要发给这台桌面机的入口地址。
        assertEquals("http://192.168.101.61:9303", ref.hostBaseUrl)
    }

    @Test
    fun `本地实例没有桌面出处`() {
        assertNull(
            AgentInstance(
                id = "inst_1",
                name = "code",
                baseUrl = "http://192.168.101.61:9202",
                online = true,
                isCurrent = false,
            ).desktop
        )
    }

    // ===== reconcileActiveInstance:activate 后不被陈旧目录降级 =====

    private fun desktopActive(online: Boolean = true, baseUrl: String = "http://192.168.101.61:9305") =
        AgentInstance(
            id = "desktop:host-1:ws_1",
            name = "code",
            baseUrl = baseUrl,
            online = online,
            isCurrent = false,
            desktop = DesktopWorkspaceRef(
                hostId = "host-1",
                hostBaseUrl = "http://192.168.101.61:9303",
                workspaceId = "ws_1",
            ),
        )

    @Test
    fun `刚 activate 的桌面工作区不被陈旧的离线目录降级`() {
        // 回归:activate 把工作区拉起来后,目录里的 15s TTL 旧快照还标着
        // running=false → online=false。若直接采用,「新建会话」按钮置灰。
        val current = desktopActive(online = true)
        val staleDir = listOf(entry(running = false).toAgentInstance())
        val merged = reconcileActiveInstance(current, staleDir)
        assertNotNull(merged)
        assertTrue(merged!!.online)
        // 地址以 activate 返回的为准 —— 旧快照里的端口可能已过期。
        assertEquals(current.baseUrl, merged.baseUrl)
    }

    @Test
    fun `陈旧的离线目录只更新显示名`() {
        val current = desktopActive(online = true)
        val staleDir = listOf(
            entry(running = false, name = "改名后").toAgentInstance()
        )
        val merged = reconcileActiveInstance(current, staleDir)
        assertNotNull(merged)
        assertTrue(merged!!.online)
        assertEquals("改名后", merged.name)
    }

    @Test
    fun `目录里是更新的在线条目时正常采用`() {
        val current = desktopActive(online = true)
        val fresh = entry(running = true, port = 9305).toAgentInstance()
        val merged = reconcileActiveInstance(current, listOf(fresh))
        assertNotNull(merged)
        assertTrue(merged!!.online)
        assertEquals(fresh.baseUrl, merged.baseUrl)
    }

    @Test
    fun `current 本身离线时按普通规则用目录同地址条目`() {
        val current = desktopActive(online = false, baseUrl = "http://192.168.101.61:9305")
        val dirEntry = AgentInstance(
            id = "desktop:host-1:ws_1",
            name = "code-new",
            baseUrl = "http://192.168.101.61:9305",
            online = false,
            isCurrent = false,
            desktop = current.desktop,
        )
        val merged = reconcileActiveInstance(current, listOf(dirEntry))
        assertNotNull(merged)
        assertEquals("code-new", merged!!.name)
    }

    @Test
    fun `current 为 null 时合并结果也为 null`() {
        assertNull(reconcileActiveInstance(null, listOf(entry().toAgentInstance())))
    }

    @Test
    fun `非桌面实例按地址匹配目录,不触发保护逻辑`() {
        val current = AgentInstance(
            id = "inst_1", name = "code", baseUrl = "http://192.168.101.61:9202",
            online = true, isCurrent = false,
        )
        val dirEntry = current.copy(name = "code-renamed", online = false)
        val merged = reconcileActiveInstance(current, listOf(dirEntry))
        assertNotNull(merged)
        assertFalse(merged!!.online)
        assertEquals("code-renamed", merged.name)
    }
}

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
}

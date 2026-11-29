// data/DesktopWorkspaceUrlTest.kt — 桌面端地址派生与归一化的纯函数测试
//
// 这些值会被拼进 API 路径、也会交给原生 Agent 当 baseUrl —— 算错就是
// 「连不上」或「连到别的机器上」。
package io.github.hotmanxp.lanagent.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopWorkspaceUrlTest {

    @Test
    fun `工作区 baseUrl 用入口的主机名加工作区自己的端口`() {
        assertEquals(
            "http://192.168.101.61:9305",
            desktopWorkspaceBaseUrl("http://192.168.101.61:9303", 9305),
        )
    }

    @Test
    fun `入口是 https 时工作区也用 https`() {
        assertEquals(
            "https://mac-mini.local:9305",
            desktopWorkspaceBaseUrl("https://mac-mini.local:9303", 9305),
        )
    }

    @Test
    fun `端口没分配时没有 baseUrl(要先 activate 才拿得到地址)`() {
        assertEquals("", desktopWorkspaceBaseUrl("http://192.168.101.61:9303", 0))
    }

    @Test
    fun `入口地址带尾斜杠不影响推导`() {
        assertEquals(
            "http://192.168.101.61:9305",
            desktopWorkspaceBaseUrl("http://192.168.101.61:9303/", 9305),
        )
    }

    @Test
    fun `归一化补 scheme`() {
        assertEquals("http://192.168.101.61:9303", normalizeDesktopUrl("192.168.101.61:9303"))
        assertEquals("http://192.168.101.61:9303", normalizeDesktopUrl("  192.168.101.61:9303  "))
    }

    @Test
    fun `归一化保留已有 scheme 并去尾斜杠`() {
        assertEquals("http://192.168.101.61:9303", normalizeDesktopUrl("http://192.168.101.61:9303/"))
        assertEquals("https://mac-mini.local", normalizeDesktopUrl("https://mac-mini.local/"))
    }

    @Test
    fun `非 http 协议不洗白成合法地址`() {
        // 带 scheme 的原样保留 —— 校验会拒掉它,不能偷偷补 http:// 让它看着合法。
        assertEquals("ftp://192.168.101.61", normalizeDesktopUrl("ftp://192.168.101.61"))
        assertFalse(isDesktopUrlValid("ftp://192.168.101.61"))
        assertFalse(isDesktopUrlValid("javascript:alert(1)"))
    }

    @Test
    fun `空地址不合法`() {
        assertEquals("", normalizeDesktopUrl("   "))
        assertFalse(isDesktopUrlValid(""))
    }

    @Test
    fun `正常地址合法`() {
        assertTrue(isDesktopUrlValid("192.168.101.61:9303"))
        assertTrue(isDesktopUrlValid("http://192.168.101.61:9303"))
        assertTrue(isDesktopUrlValid("http://mac-mini.local"))
    }
}

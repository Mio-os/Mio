package com.mine.mio.core.browser

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 防止后台内存回调误清空用户主动打开或浏览过的内置浏览器标签页。 */
class BrowserSessionCloseIdleTest {

    @Test fun `用户主动交互过的浏览器标签在切后台低内存回收时绝不被误清空`() {
        val session = BrowserSession()
        session.core.tabs += BrowserTabRuntime("t1", view = null, bridge = null, url = "https://example.com")
        session.core.activeTabId = "t1"
        session.core.foreground = false
        session.core.manual = false
        session.core.userOpened = true

        assertFalse(session.closeIfIdle(), "用户打开/浏览过的标签不得被 closeIfIdle 销毁")
        assertEquals(1, session.core.tabs.size)
    }

    @Test fun `仅纯 AI 遗留且后台无人占用的标签页允许在极端低内存下回收`() {
        val session = BrowserSession()
        session.core.tabs += BrowserTabRuntime("t1", view = null, bridge = null, url = "https://example.com")
        session.core.activeTabId = "t1"
        session.core.foreground = false
        session.core.manual = false
        session.core.userOpened = false

        assertTrue(session.closeIfIdle())
        assertTrue(session.core.tabs.isEmpty())
    }
}

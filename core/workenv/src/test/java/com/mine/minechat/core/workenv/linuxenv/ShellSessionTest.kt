package com.mine.minechat.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 哨兵帧解析四态 + nonce 形态（纯函数钉死；会话进程交互归 T19 真机）。
 */
class ShellSessionTest {

    private val prefix = "__MC_abc123__"

    @Test
    fun `整行哨兵解析出退出码`() {
        assertEquals(0, ShellSession.parseMarker("${prefix}0", prefix))
        assertEquals(127, ShellSession.parseMarker("${prefix}127", prefix))
    }

    @Test
    fun `行中夹带哨兵文本不误触发`() {
        assertNull(ShellSession.parseMarker("echo ${prefix}0", prefix))
        assertNull(ShellSession.parseMarker("${prefix}0 尾巴", prefix))
    }

    @Test
    fun `异 nonce 不误触发`() {
        assertNull(ShellSession.parseMarker("__MC_other__0", prefix))
    }

    @Test
    fun `数字缺失或畸形不误触发`() {
        assertNull(ShellSession.parseMarker(prefix, prefix))
        assertNull(ShellSession.parseMarker("${prefix}abc", prefix))
        assertNull(ShellSession.parseMarker("${prefix}-1", prefix))
    }

    @Test
    fun `nonce 十六位且每命令不同`() {
        val a = ShellSession.newNonce()
        val b = ShellSession.newNonce()
        assertEquals(16, a.length)
        assertTrue(a != b)
        assertTrue(a.all { it in '0'..'9' || it in 'a'..'f' })
    }
}

package com.mine.minechat.core.workenv.tool

import com.mine.minechat.core.workenv.linuxenv.ShellResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `workenv_shell` 结果文本拼装纯函数钉形（M2方案 §3.6）：
 * 结果行 `exit=<n> · <ms>ms · mode=<session|oneshot>` + 合流输出（尾空白裁剪）；
 * 非零退出码原样回填（不是失败）；截断尾注 / 超时带部分输出 / 拒绝文本逐字对契约。
 */
class ShellResultTextTest {

    private fun result(
        exit: Int = 0,
        output: String = "",
        truncated: Boolean = false,
        timedOut: Boolean = false,
        elapsedMs: Long = 42L,
        mode: String = "session",
    ) = ShellResult(exit, output, truncated, timedOut, elapsedMs, mode)

    @Test
    fun `成功结果行_退出码耗时形态加正文_尾空白裁剪`() {
        val text = ShellResultText.success(result(exit = 0, output = "total 8\ndrwxr-xr-x\n\n"))
        assertEquals("exit=0 · 42ms · mode=session\ntotal 8\ndrwxr-xr-x", text)
    }

    @Test
    fun `非零退出码原样回填_不转失败文本`() {
        val text = ShellResultText.success(result(exit = 127, output = "sh: foo: not found", mode = "oneshot"))
        assertTrue(text.startsWith("exit=127 · 42ms · mode=oneshot"))
        assertTrue(text.contains("not found"))
    }

    @Test
    fun `无输出占位_结果行形态不变`() {
        assertEquals("exit=0 · 42ms · mode=session\n（无输出）", ShellResultText.success(result()))
    }

    @Test
    fun `截断进结果行尾注_限额明示`() {
        val text = ShellResultText.success(result(output = "x".repeat(10), truncated = true))
        assertTrue(text.startsWith("exit=0 · 42ms · mode=session · ${ShellResultText.TRUNCATED_NOTE}"))
        assertTrue(text.contains("128KB"))
    }

    @Test
    fun `超时文本_有部分输出则带上供自纠`() {
        val partial = ShellResultText.timeout(30, result(output = "half done\n", timedOut = true))
        assertTrue(partial.startsWith("命令超时（30s）已终止"))
        assertTrue(partial.contains("half done"))
        // 无部分输出 = 单行，不拖空尾巴
        assertEquals("命令超时（5s）已终止", ShellResultText.timeout(5, result(timedOut = true)))
    }

    @Test
    fun `拒绝文本对方案契约_工具层负责加 ❌ 前缀`() {
        assertEquals("用户拒绝了该命令", ShellResultText.DENIED)
        assertEquals("❌ 用户拒绝了该命令", WorkEnvToolContext.err(ShellResultText.DENIED).text)
    }
}

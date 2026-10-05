package com.mine.minechat.core.workenv.probe

import com.mine.minechat.core.workenv.filecore.WorkEnvLimits
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * [RipgrepRunner] argv 纯函数 3 例（钉形，不真跑 rg）：
 * 安全口径 = 数组式 argv、pattern 走 `-e` 显式位、`--hidden --no-ignore` 对齐 Kotlin 回退。
 */
class RipgrepArgvTest {

    @Test
    fun `grepArgv 完整形态（大小写 + glob 全开）`() {
        val argv = RipgrepRunner.grepArgv("/data/app/lib/librg.so", "find", ignoreCase = true, globPattern = "*.kt")
        assertEquals(
            listOf(
                "/data/app/lib/librg.so",
                "--line-number", "--no-heading", "--color", "never",
                "--hidden", "--no-ignore",
                "--max-filesize", WorkEnvLimits.GREP_MAX_FILE_BYTES.toString(),
                "--max-columns", WorkEnvLimits.MAX_LINE_CHARS.toString(), "--max-columns-preview",
                "--path-separator", "/",
                "-i",
                "-g", "*.kt",
                "-e", "find",
            ),
            argv,
        )
    }

    @Test
    fun `grepArgv 极简形态（无 -i 无 -g；减号开头 pattern 仍安坐 -e 之后）`() {
        val argv = RipgrepRunner.grepArgv("rg", "-rm-rf", ignoreCase = false, globPattern = null)
        assertFalse(argv.contains("-i"))
        assertFalse(argv.contains("-g"))
        assertEquals(listOf("-e", "-rm-rf"), argv.takeLast(2)) // 防被当选项：-e 显式位钉死
        assertTrue(argv.indexOf("--no-ignore") > 0)
    }

    @Test
    fun `filesArgv 形态（--files 领衔、glob 可选）`() {
        assertEquals(
            listOf("rg", "--files", "--hidden", "--no-ignore", "--color", "never", "--path-separator", "/"),
            RipgrepRunner.filesArgv("rg", null),
        )
        assertEquals(
            listOf("rg", "--files", "--hidden", "--no-ignore", "--color", "never", "--path-separator", "/", "-g", "src/*"),
            RipgrepRunner.filesArgv("rg", "src/*"),
        )
    }
}

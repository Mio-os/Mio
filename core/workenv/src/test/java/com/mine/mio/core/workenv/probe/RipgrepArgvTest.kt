package com.mine.mio.core.workenv.probe

import com.mine.mio.core.workenv.filecore.GrepFileCount
import com.mine.mio.core.workenv.filecore.WorkEnvLimits
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// RipgrepRunner argv 纯函数钉形 + --json / -l / -c 解析验证（含正文冒号/时间戳与文件名冒号免疫）。
class RipgrepArgvTest {

    @Test
    fun `grepArgv 完整形态（content 走 --json，默认排 git 目录，支持 multiline 与 type）`() {
        val argv = RipgrepRunner.grepArgv(
            "/data/app/lib/librg.so",
            "find",
            GrepOptions(
                ignoreCase = true,
                globPattern = "*.kt",
                mode = GrepMode.CONTENT,
                multiline = true,
                fileType = "kotlin",
                includeHidden = true,
                noIgnore = true,
            ),
        )
        assertEquals(
            listOf(
                "/data/app/lib/librg.so",
                "--json",
                "--max-filesize", WorkEnvLimits.GREP_MAX_FILE_BYTES.toString(),
                "--path-separator", "/",
                "-g", "!.git",
                "-g", "!.git/**",
                "--hidden",
                "--no-ignore",
                "-i",
                "-U", "--multiline-dotall",
                "-t", "kotlin",
                "-g", "*.kt",
                "-e", "find",
            ),
            argv,
        )
    }

    @Test
    fun `grepArgv 极简形态与 files_with_matches 及 count 模式直传原生旗标`() {
        val argv = RipgrepRunner.grepArgv("rg", "-rm-rf", ignoreCase = false, globPattern = null)
        assertFalse(argv.contains("-i"))
        assertFalse(argv.contains("--hidden"))
        assertFalse(argv.contains("--no-ignore"))
        assertEquals(listOf("-e", "-rm-rf"), argv.takeLast(2))

        val filesArgv = RipgrepRunner.grepArgv("rg", "foo", GrepOptions(mode = GrepMode.FILES_WITH_MATCHES))
        assertTrue(filesArgv.contains("--files-with-matches"))
        assertFalse(filesArgv.contains("--json"))

        val countArgv = RipgrepRunner.grepArgv("rg", "foo", GrepOptions(mode = GrepMode.COUNT))
        assertTrue(countArgv.contains("--count"))
        assertTrue(countArgv.contains("--with-filename"))
    }

    @Test
    fun `filesArgv 形态（默认遵循 gitignore 且排 git 目录，支持 hidden 与 no_ignore 开关）`() {
        assertEquals(
            listOf("rg", "--files", "--color", "never", "--path-separator", "/", "-g", "!.git", "-g", "!.git/**"),
            RipgrepRunner.filesArgv("rg", null),
        )
        assertEquals(
            listOf(
                "rg", "--files", "--color", "never", "--path-separator", "/",
                "-g", "!.git", "-g", "!.git/**", "--hidden", "--no-ignore", "-g", "src/*",
            ),
            RipgrepRunner.filesArgv("rg", "src/*", includeHidden = true, noIgnore = true),
        )
    }

    @Test
    fun `parseJsonHits 免疫正文时间戳冒号与路径冒号`() {
        val runner = RipgrepRunner(null)
        val ndjson = listOf(
            """{"type":"begin","data":{"path":{"text":"logs/a:b.log"}}}""",
            """{"type":"match","data":{"path":{"text":"./logs/a:b.log"},"lines":{"text":"2026-12-03 12:34:56 ERROR http://localhost:8080:boom\n"},"line_number":42}}""",
            """{"type":"end","data":{}}""",
        )
        val out = runner.parseJsonHits(ndjson, maxResults = 10) as RgOutcome.Hits
        assertFalse(out.truncated)
        assertEquals(1, out.hits.size)
        assertEquals("logs/a:b.log", out.hits[0].relPath)
        assertEquals(42, out.hits[0].lineNumber)
        assertEquals("2026-12-03 12:34:56 ERROR http://localhost:8080:boom", out.hits[0].text)
    }

    @Test
    fun `parseCountLines 保留含冒号路径的精确计数`() {
        val runner = RipgrepRunner(null)
        val out = runner.parseCountLines(listOf("./dir/a:b.log:19654", "plain.kt:3"), maxFiles = 10) as RgOutcome.Counts
        assertFalse(out.truncated)
        assertEquals(
            listOf(GrepFileCount("dir/a:b.log", 19654), GrepFileCount("plain.kt", 3)),
            out.counts,
        )
    }
}

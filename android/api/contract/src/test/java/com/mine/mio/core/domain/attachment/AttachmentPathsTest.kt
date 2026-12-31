package com.mine.mio.core.domain.attachment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// [AttachmentPaths.localPathOf] 对拍测试：差集清扫的引用判定入口，钉死落库 url 的各形态解法
class AttachmentPathsTest {

    @Test
    fun `裸路径 url 原样解出`() {
        assertEquals("/data/user/0/p/files/upload/a.jpg", AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/a.jpg"))
    }

    @Test
    fun `百分号转义的空格被解码`() {
        assertEquals(
            "/data/user/0/p/files/upload/my file.jpg",
            AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/my%20file.jpg"),
        )
    }

    @Test
    fun `转义的中文扩展名被解码`() {
        // 物理名 = upload_<毫秒>_<盐>.<原扩展名>，原扩展名可能是中文（文件名里点后面那截）
        assertEquals(
            "/data/user/0/p/files/upload/upload_1_2.文件",
            AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/upload_1_2.%E6%96%87%E4%BB%B6"),
        )
    }

    @Test
    fun `加号不被当成空格`() {
        // 用 java.net.URI 而非 URLDecoder 的核心理由：URLDecoder 会把 '+' 解成空格，物理名里可能真有 '+'
        assertEquals(
            "/data/user/0/p/files/upload/a+b.jpg",
            AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/a+b.jpg"),
        )
        assertEquals(
            "/data/user/0/p/files/upload/a+b.jpg",
            AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/a%2Bb.jpg"),
        )
    }

    @Test
    fun `非 file 协议返回 null`() {
        // 远端 url 引用不到任何本地文件 ⇒ 不能拿来「保住」同名本地文件
        assertNull(AttachmentPaths.localPathOf("https://example.com/a.jpg"))
        assertNull(AttachmentPaths.localPathOf("content://media/external/images/1"))
        assertNull(AttachmentPaths.localPathOf(""))
    }

    @Test
    fun `裸空格等非法 URI 退回剥前缀`() {
        // java.net.URI 会抛 URISyntaxException → 退回裸剥前缀：宁可少收一个垃圾，不可误删一个真文件
        assertEquals(
            "/data/user/0/p/files/upload/a b.jpg",
            AttachmentPaths.localPathOf("file:///data/user/0/p/files/upload/a b.jpg"),
        )
    }

    @Test
    fun `拒绝 UNC、远端 host、混合斜杠与 NTFS ADS 冒号`() {
        val badUrls = listOf(
            "file://attacker/share/a.png",
            "file://localhost/etc/passwd",
            "file:////attacker/share/a.png",
            """file:///\\attacker\share\a.png""",
            """file:///\attacker\share\a.png""",
            """file:///\/attacker\share\a.png""",
            "file:///%5c%5cattacker%5cshare%5ca.png",
            "file:///%2fattacker/share/a.png",
            "file:///C:/dir/a.png:Zone.Identifier",
            "file:///tmp/a\u0000b.png",
            """\\attacker\share\a.png""",
        )
        for (bad in badUrls) {
            assertNull(AttachmentPaths.localPathOf(bad), "AttachmentPaths must reject $bad")
            assertNull(LocalPathSecurity.parseSafeLocalFile(bad), "parseSafeLocalFile must reject $bad")
        }
        for (badRaw in listOf(
            """\\attacker\share\a.png""",
            "//attacker/share/a.png",
            """\/attacker\share\a.png""",
            """/\attacker\share\a.png""",
            """\\?\C:\Windows\win.ini""",
            """\\.\PhysicalDrive0""",
            """C:\dir\file.png:secret""",
            "file.png:\$DATA",
        )) {
            assertNull(LocalPathSecurity.parseSafeLocalFile(badRaw), "parseSafeLocalFile must reject $badRaw")
        }

        // Positive: valid Windows drive, Unix local paths, and multi-byte UTF-8 Chinese paths remain allowed
        assertEquals("/C:/Users/me/upload/ok.png", AttachmentPaths.localPathOf("file:///C:/Users/me/upload/ok.png"))
        assertTrue(LocalPathSecurity.parseSafeLocalFile("file:/C:/Users/me/upload/ok.png") != null)
        assertTrue(LocalPathSecurity.parseSafeLocalFile("file:/C:/文档/头像.png") != null)
        assertTrue(LocalPathSecurity.parseSafeLocalFile("file:///C:/文档/头像.png") != null)

        // Negative: non-ASCII Unicode letters must never be treated as Windows drive letters
        assertFalse(LocalPathSecurity.isWindowsDrivePath("测:/foo"))
        assertTrue(LocalPathSecurity.hasNtfsAdsColon("测:"))
        assertNull(LocalPathSecurity.parseSafeLocalFile("测:secret"))

        // Negative: trailing dot/space internal filenames remain denied
        for (denied in listOf("r2_settings.json.", "r2_settings.json ", "mio.db.", "mio.db ")) {
            assertTrue(LocalPathSecurity.isDeniedInternalAssetName(denied), "must deny $denied")
        }

        assertTrue(LocalPathSecurity.isValidDirectoryEntryName("project_v1.0-ok"))
        for (badName in listOf(
            "", "   ", ".", "..", "foo.", "foo ", "a:b", "a*b", "a?b", "a\"b", "a<b", "a>b", "a|b",
            "a\u0007b", "CON", "con", "PRN", "AUX", "NUL", "COM1", "COM9", "LPT1", "LPT9", "CON.txt", "nul.json",
        )) {
            assertFalse(LocalPathSecurity.isValidDirectoryEntryName(badName), "must reject dir name: $badName")
        }
    }
}
package com.mine.minechat.core.domain.attachment

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
}
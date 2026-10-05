package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessagePart
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI

/**
 * [ChatInputMapper] 文档附件 url 解码对拍台（2026-09-26 性能债务 #18）。
 *
 * 落库 url = `Uri.fromFile(file).toString()` 的**百分号转义形态**：物理名 =
 * `upload_<毫秒>_<盐>.<原扩展名>`，原扩展名取自用户文件名，可为中文/带空格
 * （`AttachmentFiles.extensionFor` 只做「最后一个点后、≤5 字符、非空白」截取，不做 ASCII 过滤）。
 * 改前 `urlToFile` 裸剥前缀 ⇒ 拼出不存在的路径 ⇒ 这类文档在提示词里被静默换成
 * `[ERROR: 文件不存在]` —— 模型看不到文件，UI 无任何提示，编译期无感。
 */
class ChatInputMapperAttachmentTest {

    /**
     * 造出与 Android `Uri.fromFile(file).toString()` **同形态**的 url：`file://` + 空 authority +
     * 百分号转义路径（空格 → %20、非 ASCII → UTF-8 转义）。
     * ⚠ 不能用 `File.toURI()` 代替（已实测）：Windows 上产出 `file:/C:/…`（单斜杠、无 authority），
     * 不以 `file://` 开头 ⇒ `localPathOf` 判「非 file 协议」返回 null，用例测不到解码分支却依旧绿（假绿）。
     */
    private fun androidFileUrlOf(f: File): String {
        val p = f.absolutePath.replace(File.separatorChar, '/')
        val rooted = if (p.startsWith("/")) p else "/$p"
        return URI("file", "", rooted, null).toASCIIString()
    }

    @Test
    fun `中文扩展名文档进提示词取到真实内容`() {
        val real = File.createTempFile("upload_1_2", ".终稿")
        try {
            real.writeText("年度总结正文ABC")
            val url = androidFileUrlOf(real)

            // 前置断言：必须真的踩在转义形态上，否则经 localPathOf 的 fallback 分支假绿
            assertTrue(url.contains("%"), "前置条件：url 应含百分号转义，实际=$url")
            assertFalse(
                File(url.removePrefix("file://")).exists(),
                "前置条件：裸剥前缀（改前形态）应解不出该文件，否则本用例区分不了修复前后",
            )

            val (text, images) = ChatInputMapper.userInputOf(listOf(ChatMessagePart.Document(url, "年度总结.终稿")))

            assertTrue(text.contains("年度总结正文ABC"), "解码后应读到真实内容，实际=$text")
            assertTrue(text.contains("## The File: 年度总结.终稿"), "文件名模板照常")
            assertFalse(text.contains("[ERROR"), "不得再出现文件不存在错误模板")
            assertTrue(images.isEmpty(), "Document 不产图")
        } finally {
            real.delete()
        }
    }

    @Test
    fun `非 file 协议文档 url 仍走文件不存在降级`() {
        val (text, _) = ChatInputMapper.userInputOf(
            listOf(ChatMessagePart.Document("https://example.com/a%20b.txt", "b.txt")),
        )
        // localPathOf 对非 file:// 返回 null ⇒ 与改前 `File("https://…").exists()==false` 同一降级语义
        assertTrue(text.contains("[ERROR: 文件不存在]"))
    }
}

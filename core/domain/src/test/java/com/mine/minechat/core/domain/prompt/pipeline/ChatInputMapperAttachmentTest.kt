package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.TavernPreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.net.URI

// [ChatInputMapper] 文档附件 url 解码对拍：落库 url 是百分号转义形态（扩展名可中文/带空格），须解码后取回真实文件。
class ChatInputMapperAttachmentTest {

    // 造出与 Android `Uri.fromFile(file).toString()` 同形态的 file:// 百分号转义 url。
    // 不可用 `File.toURI()` 代替：Windows 上产出 `file:/C:/…` 不以 file:// 开头，用例会假绿。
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

    // 2026-11-13 归一化：视频等二进制附件降一行占位符，不再全量 readText（改前 50MB 视频进 5000 万乱码字符）
    @Test
    fun `视频文档降级占位符不再全量读文本`() {
        val real = File.createTempFile("upload_9_9", ".mp4")
        try {
            real.writeBytes(
                byteArrayOf(0, 0, 0, 24) + "ftyp".toByteArray(Charsets.US_ASCII) +
                    "isom".toByteArray(Charsets.US_ASCII) + ByteArray(2048),
            )
            val parts = listOf(ChatMessagePart.Document(androidFileUrlOf(real), "片段.mp4"))
            val (text, images) = ChatInputMapper.userInputOf(parts)
            val video = ChatInputMapper.videosOf(parts).single()
            assertEquals("video/mp4", video.mime)
            assertEquals(parts.single().url, video.url)
            val result = PromptBuilder.build(
                card = PipelineCard(name = "助手", firstMes = "你好"),
                preset = TavernPreset("test", "test", entries = listOf(
                    PresetEntry(entryIndex = 0, identifier = "chatHistory", marker = true),
                )),
                history = listOf(
                    PipelineHistoryMessage("user", text, videos = listOf(video)),
                    PipelineHistoryMessage("assistant", "已看"),
                    PipelineHistoryMessage("user", "继续"),
                ),
            )
            val userTurns = ChatInputMapper.toPromptMessages(result.messages).filter { it.role == "user" }
            assertEquals(listOf(video), userTurns.first().videos)
            assertTrue(userTurns.last().videos.isEmpty())
            assertTrue(text.contains("[视频文件: 片段.mp4 | "), "应降占位符，实际=$text")
            assertFalse(text.contains("<file>"), "二进制绝不进文本通道")
            assertFalse(text.contains("[ERROR"), "文件在场不得报错")
            assertTrue(images.isEmpty(), "Document 不产图")
        } finally {
            real.delete()
        }
    }
}
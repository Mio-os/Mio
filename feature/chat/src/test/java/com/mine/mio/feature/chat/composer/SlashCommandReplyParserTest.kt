package com.mine.mio.feature.chat.composer

import org.junit.Assert.assertEquals
import org.junit.Test

class SlashCommandReplyParserTest {

    @Test
    fun `parses status markdown into clean headings and key-value rows without raw markers`() {
        val raw = """
            ### 会话状态
            - 会话：`s-123`
            - 模型：GPT-5 (`gpt-5`)
            - 权限档位：`GUARDED`
            - 历史消息：12 条
        """.trimIndent()

        assertEquals(
            listOf(
                SlashReplyBlock.Heading("会话状态"),
                SlashReplyBlock.KeyValue("会话", "s-123"),
                SlashReplyBlock.KeyValue("模型", "GPT-5 (gpt-5)"),
                SlashReplyBlock.KeyValue("权限档位", "GUARDED"),
                SlashReplyBlock.KeyValue("历史消息", "12 条"),
            ),
            parseSlashReplyBlocks(raw),
        )
    }

    @Test
    fun `preserves non-kv bullet entries and paragraphs cleanly`() {
        val raw = """
            **内置命令**
            - `/help` — 列出全部命令
            输入 `/context reset` 还原遮罩。
        """.trimIndent()

        assertEquals(
            listOf(
                SlashReplyBlock.Heading("内置命令"),
                SlashReplyBlock.Bullet("/help — 列出全部命令"),
                SlashReplyBlock.Paragraph("输入 /context reset 还原遮罩。"),
            ),
            parseSlashReplyBlocks(raw),
        )
    }
}

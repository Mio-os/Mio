package com.mine.mio.feature.chat.composer

import com.mine.mio.core.domain.command.SlashCommand
import com.mine.mio.core.domain.command.SlashCommandResult
import com.mine.mio.core.domain.command.SlashCommandSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SlashCommandQueryTest {

    private val sample = listOf(
        SlashCommand("help", "列出所有命令", "/help", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
        SlashCommand("compact", "压缩会话上下文", "/compact", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
        SlashCommand("context", "查看无损上下文视图", "/context [reset]", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
        SlashCommand("mode", "切换权限档位", "/mode <plan|guarded|full>", SlashCommandSource.BUILTIN, execute = { SlashCommandResult.Pass }),
    )

    @Test
    fun `plain text or multiline input does not trigger slash popup`() {
        assertNull(parseSlashDraftQuery("hello"))
        assertNull(parseSlashDraftQuery(" /help"))
        assertNull(parseSlashDraftQuery("/help\nsecond line"))
    }

    @Test
    fun `bare slash lists all commands and prefix narrows matches`() {
        val bare = parseSlashDraftQuery("/")!!
        assertEquals(4, filterSlashCommands(sample, bare).size)

        val prefix = parseSlashDraftQuery("/co")!!
        assertEquals(listOf("compact", "context"), filterSlashCommands(sample, prefix).map { it.name })
    }

    @Test
    fun `args input keeps exact matched command clickable with parsed args`() {
        val withArgs = parseSlashDraftQuery("/mode full")!!
        assertEquals("mode", withArgs.token)
        assertEquals("full", withArgs.args)
        assertEquals(listOf("mode"), filterSlashCommands(sample, withArgs).map { it.name })
    }

    @Test
    fun `unknown slash path returns empty match so panel hides`() {
        val path = parseSlashDraftQuery("/usr/bin/env")!!
        assertEquals(emptyList<SlashCommand>(), filterSlashCommands(sample, path))
    }
}

package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatPromptKnowledgeTest {
    private val fixtures = ChatPromptAssemblerRouteTest()

    @Test
    fun `knowledge loads only at a placed preset macro and stays literal`() = runBlocking {
        val preset = fixtures.customPreset("p1").let { base ->
            base.copy(entries = base.entries + PresetEntry(0, "knowledge", content = "{{knowledge_retrieval}}"))
        }
        var calls = 0
        val assembler = fixtures.assembler(mapOf("p1" to preset))
        val result = assembler.assemble(
            fixtures.assistant("p1"), SessionConfig(presetId = "p1", knowledgeBaseId = "kb"), "gpt",
            emptyList(), fixtures.userInput,
            beforeRunKnowledge = { library, query ->
                calls++
                assertEquals("kb", library)
                assertEquals("你好", query)
                "引用 {{char}} 保持原文"
            },
        )
        assertEquals(1, calls)
        assertTrue(result.messages.any { it.role == "system" && it.texts.any { text -> "引用 {{char}} 保持原文" in text } })
        assertTrue(result.messages.none { it.role == "tool" })
    }

    @Test
    fun `unbound or inactive retrieval placeholders leave no prompt residue`() = runBlocking {
        val macro = PresetEntry(0, "knowledge", content = "{{knowledge_retrieval}}")
        suspend fun assemble(entry: PresetEntry?, baseId: String) {
            val preset = fixtures.customPreset("p1").let { it.copy(entries = it.entries + listOfNotNull(entry)) }
            val result = fixtures.assembler(mapOf("p1" to preset)).assemble(
                fixtures.assistant("p1"), SessionConfig(presetId = "p1", knowledgeBaseId = baseId), "gpt",
                emptyList(), fixtures.userInput, beforeRunKnowledge = { _, _ -> error("retrieval should be skipped") },
            )
            assertTrue(result.messages.flatMap { it.texts }.none { "knowledge_retrieval" in it || "MC_KNOWLEDGE_" in it })
        }
        assemble(macro, "")
        assemble(macro.copy(enabled = false), "kb")
        assemble(macro.copy(mounted = false), "kb")
        assemble(null, "kb")
    }

    @Test
    fun `regeneration uses existing user text and empty results leave no extra message`() = runBlocking {
        val preset = TavernPreset(
            id = "p1", name = "Retrieval",
            entries = listOf(
                PresetEntry(0, "knowledge", content = "{{knowledge_retrieval}}"),
                PresetEntry(1, "chatHistory"),
            ),
        )
        var called = false
        val result = fixtures.assembler(mapOf("p1" to preset)).assemble(
            fixtures.assistant("p1"), SessionConfig(presetId = "p1", knowledgeBaseId = "kb"), "gpt",
            listOf(ChatMessage("original", ChatRole.User, fixtures.userInput)), emptyList(),
            beforeRunKnowledge = { _, query ->
                called = true
                assertEquals("你好", query)
                ""
            },
        )
        assertTrue(called)
        assertEquals(listOf("user"), result.messages.map { it.role })
        assertEquals(listOf("你好"), result.messages.single().texts)
    }
}

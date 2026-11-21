package com.mine.minechat.core.domain.workspace

import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkspacePromptTest {
    @Test
    fun `macro placement preserves order and injects a shared literal document once`() = runTest {
        val files = Files(
            mapOf("AGENTS.md" to "ignored", "AGENTS.override.md" to "{{user}}",
                "CLAUDE.md" to "@docs/shared.md", "GEMINI.md" to "@docs/shared.md",
                "docs/shared.md" to "shared content"),
        )
        val (prompt, messages) = prepare(files, listOf("static", "{{project_instructions}}", "{{project_claude}}", "{{cwd}}"))
        val text = prompt.render(messages, emptySet()).joinToString("\n") { it.texts.single() }
        assertTrue(text.startsWith("static"))
        assertTrue(text.contains("{{user}}"))
        assertTrue("ignored" !in text)
        assertEquals(1, Regex("shared content").findAll(text).count())
        assertTrue(text.indexOf("GEMINI.md") < text.indexOf("AGENTS.override.md"))
        assertTrue(text.endsWith("/workspace"))
    }

    @Test
    fun `nested write waits once for the next request and scoped rules do not cross siblings`() = runTest {
        val files = Files(mapOf("api/AGENTS.md" to "API RULES", "web/AGENTS.md" to "WEB RULES"))
        val run = WorkspaceRun(SessionConfig(workspaceContext = true), "/workspace", files)
        val (prompt, messages) = prepare(files, listOf("{{project_agents}}"), run)
        assertTrue(prompt.render(messages, emptySet()).isEmpty())
        assertTrue(run.touch(listOf("api/main.kt"), true))
        val api = prompt.render(messages, emptySet()).single().texts.single()
        assertTrue("API RULES" in api && "WEB RULES" !in api)
        assertFalse(run.touch(listOf("api/main.kt"), true))
        prompt.render(messages, emptySet())
        run.touch(listOf("web/main.kt"), false)
        val web = prompt.render(messages, emptySet()).single().texts.single()
        assertTrue("WEB RULES" in web && "API RULES" !in web)
    }

    @Test
    fun `same frozen placement renders live capability and expires on binding change`() = runTest {
        val files = Files(emptyMap())
        val (prompt, messages) = prepare(files, listOf("{{executionEnvironment}}"))
        assertTrue(prompt.render(messages, emptySet()).isEmpty())
        assertEquals("shell", prompt.render(messages, setOf("shell")).single().texts.single())
        files.current = false
        assertTrue(prompt.render(messages, setOf("shell")).isEmpty())
    }

    @Test
    fun `plain and disabled entries do not probe project files`() = runTest {
        val files = Files(mapOf("AGENTS.md" to "data"))
        val run = WorkspaceRun(SessionConfig(workspaceContext = true), "/workspace", files)
        val preset = TavernPreset("test", "test", entries = listOf(
            PresetEntry(0, "enabled", content = "static"),
            PresetEntry(1, "disabled", enabled = false, content = "{{project_agents}}"),
        ))
        assertEquals(null, WorkspacePrompt.place(preset, run, null, null))
        assertEquals(emptyList(), files.reads)
    }

    private fun prepare(files: Files, texts: List<String>, run: WorkspaceRun =
        WorkspaceRun(SessionConfig(workspaceContext = true), "/workspace", files),
    ): Pair<WorkspacePrompt, List<PromptMessage>> {
        val entries = texts.mapIndexed { i, text -> PresetEntry(i, "entry$i", content = text) }
        val preset = TavernPreset("test", "test", entries = entries)
        val prompt = checkNotNull(WorkspacePrompt.place(preset, run, null, null))
        return prompt to prompt.preset.entries.map { PromptMessage("system", listOf(it.content)) }
    }

    private class Files(private val content: Map<String, String>) : WorkspaceFiles {
        val reads = mutableListOf<String>()
        var current = true
        override suspend fun isCurrent() = current
        override suspend fun directoryFor(path: String) = path.substringBeforeLast('/', "")
        override suspend fun directories(path: String, limit: Int) = emptyList<String>()
        override suspend fun environment(tools: Set<String>) = tools.joinToString()
        override suspend fun read(path: String, limit: Int): WorkspaceText? {
            reads += path
            return content[path]?.let { WorkspaceText(path, it) }
        }
    }
}

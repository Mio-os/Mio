package com.mine.minechat.core.domain.prompt.memory

import com.mine.minechat.core.domain.prompt.pipeline.ChatPromptAssemblerRouteTest
import com.mine.minechat.core.domain.prompt.preset.MemoryPresets
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.STORY_PRESET_ID
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class StorySceneMemoryTest {
    @Test
    fun `a regenerated scene inherits ancestors and only uses its own changes`() {
        val opening = reply("opening", "林岚受过伤。", "旧伤", "林岚", "伤势", "未愈")
        val original = reply("original", "林岚把钥匙交给周远。", "转交钥匙", "周远", "持有物", "钥匙")
        val sibling = reply("sibling", "林岚把钥匙藏在衣袋。", "藏匿钥匙", "林岚", "持有物", "钥匙")
        val previous = StorySceneMemory.context(listOf(opening, original), "")
        val regenerated = StorySceneMemory.context(listOf(opening, sibling), "")
        assertContains(previous, "周远 · 持有物 = 钥匙")
        assertContains(regenerated, "林岚 · 持有物 = 钥匙")
        assertContains(regenerated, "[opening] 旧伤")
        assertFalse("转交钥匙" in regenerated)
        assertFalse("藏匿钥匙" in previous)
    }

    @Test
    fun `later state overwrites earlier state while both experiences remain available`() {
        val injured = reply("injured", "林岚右臂受伤。", "伏击受伤", "林岚", "伤势", "右臂受伤")
        val healed = reply("healed", "林岚的右臂已经痊愈。", "伤势恢复", "林岚", "伤势", "痊愈")
        val context = StorySceneMemory.context(listOf(injured, healed), "林岚")
        assertContains(context, "林岚 · 伤势 = 痊愈")
        assertContains(context, "[injured] 伏击受伤")
        assertFalse("林岚 · 伤势 = 右臂受伤" in context)
    }

    @Test
    fun `cancelled and unsupported scene claims do not become canon`() {
        val kept = reply("scene", "林岚把钥匙给了周远。", "交接钥匙", "周远", "持有物", "钥匙").parts
        assertEquals(1, StorySceneMemory.forPersistence(kept, completed = false).size)
        assertEquals(1, StorySceneMemory.forPersistence(listOf(ChatMessagePart.Text("场景讨论"), kept.last()), completed = true).size)
        assertEquals(2, StorySceneMemory.forPersistence(kept + kept.last(), completed = true).size)
    }

    @Test
    fun `writing preset injects branch canon only when the scene automation is active`() = runBlocking {
        val story = MemoryPresets.createStory().copy(id = STORY_PRESET_ID)
        val fixture = ChatPromptAssemblerRouteTest()
        val assembler = fixture.assembler(mapOf(story.id to story))
        val history = listOf(reply("scene", "林岚收好钥匙。", "获得钥匙", "林岚", "持有物", "钥匙"))
        val task = AutomationTask("custom-story", "续写", "保持第一人称", anchorType = "SESSION", anchorId = "book",
            action = AutomationAction.STORY_SCENE)
        suspend fun prompt(action: AutomationTask?) = assembler.assemble(
            fixture.assistant(story.id), SessionConfig(presetId = story.id), "gpt",
            history, listOf(ChatMessagePart.Text("继续写林岚")), sessionId = "book",
            storyAction = action, toolNames = if (action == null) emptySet() else setOf(StorySceneMemory.TOOL),
        ).messages
        val active = prompt(task)
        val activeText = active.flatMap { it.texts }.joinToString("\n")
        assertContains(activeText, "保持第一人称")
        assertContains(activeText, "[scene] 获得钥匙")
        assertContains(activeText, "调用 memory_scene")
        assertFalse(active.any { it.role == "tool" })
        val inactive = prompt(null).flatMap { it.texts }.joinToString("\n")
        assertFalse("获得钥匙" in inactive)
        assertFalse("调用 memory_scene" in inactive)
        assertFalse("story_memory" in inactive)
    }

    private fun reply(id: String, evidence: String, event: String, subject: String, field: String, value: String): ChatMessage {
        val scene = StorySceneMemory.Scene(event, evidence, listOf(StorySceneMemory.Change(subject, field, value)))
        return ChatMessage(id, ChatRole.Assistant, listOf(
            ChatMessagePart.Text(evidence),
            ChatMessagePart.Tool(StorySceneMemory.TOOL, StorySceneMemory.RECEIPT, Json.encodeToString(scene)),
        ))
    }
}

package com.mine.minechat.core.repository

import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTrigger
import com.mine.minechat.core.model.MEMORY_CONSOLIDATION_TASK_ID
import com.mine.minechat.core.model.STORY_SCENE_TASK_ID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AutomationTaskSettingsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `startup can save and read the built in story task settings`() {
        val settings = TaskSettings(emptyList(), AutomationAction.STORY_SCENE)

        assertEquals(settings, TaskSettings.decode(json, STORY_SCENE_TASK_ID, settings.encode(json)))
    }

    @Test
    fun `saved recipes keep their user input and use the new history choices`() {
        val expected = mapOf("INSTRUCTION" to ("NONE" to 4), "TRIGGER_TURN" to ("RECENT" to 1),
            "RECENT" to ("RECENT" to 4), "INCREMENTAL" to ("RECENT" to 6))
        for ((old, range) in expected) {
            val raw = """{"triggers":[],"recipe":{"instruction":"自定义","input":"$old","recentTurns":4,"requireWindowCommit":true}}"""
            val settings = TaskSettings.decode(json, "id", raw)
            val recipe = requireNotNull(settings.recipe)
            assertEquals("自定义", recipe.userInput)
            assertEquals(range, recipe.history.name to recipe.recentTurns)
            val saved = settings.encode(json)
            assertEquals(false, "requireWindowCommit" in saved || "instruction" in saved)
            assertEquals(settings, TaskSettings.decode(json, "id", saved))
        }
    }

    @Test
    fun `the old built in template opens with the current six turn recipe`() {
        val raw = """{"triggers":[],"recipe":{"instruction":"根据来源消息整理和核对会话、助手和全局记忆。先读取现有文件，用原消息 ID 标明来源。","mode":"SILENT","input":"INCREMENTAL","requireWindowCommit":true}}"""
        val settings = TaskSettings.decode(json, MEMORY_CONSOLIDATION_TASK_ID, raw)
        assertEquals(com.mine.minechat.core.model.memoryConsolidationRecipe(), settings.recipe)
    }

    @Test
    fun `existing trigger arrays keep their schedules when saved in the new format`() {
        val triggers = listOf(AutomationTrigger.Rounds(6))
        val old = json.encodeToString(ListSerializer(AutomationTrigger.serializer()), triggers)
        val decoded = TaskSettings.decode(json, MEMORY_CONSOLIDATION_TASK_ID, old)

        assertEquals(TaskSettings(triggers, AutomationAction.MEMORY_CONSOLIDATE), decoded)
        assertEquals(decoded, TaskSettings.decode(json, MEMORY_CONSOLIDATION_TASK_ID, decoded.encode(json)))
    }
}

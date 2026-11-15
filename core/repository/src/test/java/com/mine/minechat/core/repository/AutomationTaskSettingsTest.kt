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
    fun `existing trigger arrays keep their schedules when saved in the new format`() {
        val triggers = listOf(AutomationTrigger.Rounds(6))
        val old = json.encodeToString(ListSerializer(AutomationTrigger.serializer()), triggers)
        val decoded = TaskSettings.decode(json, MEMORY_CONSOLIDATION_TASK_ID, old)

        assertEquals(TaskSettings(triggers, AutomationAction.MEMORY_CONSOLIDATE), decoded)
        assertEquals(decoded, TaskSettings.decode(json, MEMORY_CONSOLIDATION_TASK_ID, decoded.encode(json)))
    }
}

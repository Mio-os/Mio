package com.mine.mio.core.repository

import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationHistory
import com.mine.mio.core.model.AutomationRecipe
import com.mine.mio.core.model.DispatchMode
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AutomationTaskSettingsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `startup can save and read the built in story task settings`() {
        val settings = TaskSettings(emptyList(), AutomationAction.STORY_SCENE)

        assertEquals(settings, TaskSettings.decode(json, "builtin_story_scene", settings.encode(json)))
    }

    @Test
    fun `saved recipes round trip cleanly`() {
        val recipe = AutomationRecipe(
            userInput = "自定义",
            mode = DispatchMode.SILENT,
            history = AutomationHistory.RECENT,
            recentTurns = 4,
        )
        val settings = TaskSettings(emptyList(), AutomationAction.PROMPT, recipe = recipe)
        assertEquals(settings, TaskSettings.decode(json, "id", settings.encode(json)))
    }
}

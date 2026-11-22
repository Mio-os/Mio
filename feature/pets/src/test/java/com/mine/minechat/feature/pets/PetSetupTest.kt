package com.mine.minechat.feature.pets

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.PetBinding
import com.mine.minechat.core.model.PetSettings
import com.mine.minechat.feature.pets.config.PetConfigUiState
import com.mine.minechat.feature.pets.config.PetTargetMode
import com.mine.minechat.feature.pets.model.PetModelEntry
import com.mine.minechat.feature.pets.overlay.PetOverlayController
import com.mine.minechat.feature.pets.overlay.PetOverlayPhase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PetSetupTest {
    private val entry = PetModelEntry("stored/nested/model.model3.json", "model")
    private val modelPath = entry.path
    private val assistants = listOf("first", "second").map { Assistant(id = it, name = it, avatar = "", modelId = "") }
    private val catalog = PetsCatalog(
        settings = PetSettings(PetBinding("first", "session"), modelPath = modelPath),
        assistants = assistants,
        sessions = listOf(ChatSession(id = "session", assistantId = "first", title = "Session")),
        models = listOf(entry),
        loaded = true,
    )

    @Test fun `returned permission only starts the same visible configured pet`() {
        val requested = requireNotNull(catalog.launchKey())
        assertTrue(shouldResumePetStart(requested, requested, foreground = true, granted = true))
        assertFalse(shouldResumePetStart(requested, requested, foreground = true, granted = false))
        assertFalse(shouldResumePetStart(requested, requested, foreground = false, granted = true))
        assertFalse(shouldResumePetStart(null, requested, foreground = true, granted = true))
        val updated = catalog.copy(settings = catalog.settings.copy(binding = PetBinding("second", null)))
        assertFalse(shouldResumePetStart(requested, updated.launchKey(), foreground = true, granted = true))
    }

    @Test fun `configuration shows the label of the saved target`() {
        val saved = PetConfigUiState(catalog)
        assertEquals(PetTargetMode.Session, saved.mode)
        assertEquals("Session", saved.targetLabel)
        val changed = PetConfigUiState(
            catalog.copy(settings = catalog.settings.copy(binding = PetBinding("second", null))),
        )
        assertEquals(PetTargetMode.Assistant, changed.mode)
        assertEquals("second", changed.targetLabel)
        assertNull(saved.copy(catalog = catalog.copy(sessions = emptyList())).targetLabel)
    }

    @Test fun `legacy path resolves by installed directory and missing configuration cannot start`() {
        val legacy = catalog.copy(settings = catalog.settings.copy(modelPath = "stored/../legacy/invalid.model3.json"))
        assertEquals(entry, legacy.model)
        assertEquals(catalog.launchKey(), legacy.launchKey())
        assertNull(legacy.copy(models = emptyList()).launchKey())
        assertNull(legacy.copy(sessions = emptyList()).launchKey())
    }

    @Test fun `overlay accepts one startup and ignores readiness while stopping`() {
        var started = 0
        var stopped = 0
        val overlay = PetOverlayController({ started++ }, {
            stopped++
            true
        })
        overlay.start()
        overlay.start()
        assertEquals(1, started)
        assertEquals(PetOverlayPhase.Starting, overlay.state.value.phase)
        overlay.running()
        assertEquals(PetOverlayPhase.Running, overlay.state.value.phase)

        overlay.stop()
        overlay.stop()
        overlay.running()
        assertEquals(1, stopped)
        assertEquals(PetOverlayPhase.Stopping, overlay.state.value.phase)
        overlay.stopped()
        assertEquals(PetOverlayPhase.Stopped, overlay.state.value.phase)
    }

    @Test fun `permission or render failure remains visible after overlay cleanup`() {
        val overlay = PetOverlayController({}, { true })
        overlay.start()
        overlay.stoppingWithError("悬浮窗权限已关闭")
        overlay.running()
        overlay.stopped()
        assertEquals(PetOverlayPhase.Stopped, overlay.state.value.phase)
        assertEquals("悬浮窗权限已关闭", overlay.state.value.error)
        overlay.start()
        assertNull(overlay.state.value.error)
    }
}

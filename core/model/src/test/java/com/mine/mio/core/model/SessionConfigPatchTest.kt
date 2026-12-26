package com.mine.mio.core.model

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SessionConfigPatchTest {

    @Test
    fun `SessionConfig defaults presetId to builtin_default`() {
        val cfg = SessionConfig()
        assertEquals(BUILTIN_PRESET_ID, cfg.presetId)
    }

    @Test
    fun `sanitizeSessionConfigPatch and Update reject blank presetId`() {
        for (bad in listOf("", "   ", "\t\n")) {
            val raw = JsonObject(mapOf("presetId" to JsonPrimitive(bad)))
            val patchErr = assertThrows(IllegalArgumentException::class.java) {
                sanitizeSessionConfigPatch(raw, allowWorkspaceId = false)
            }
            assertTrue(patchErr.message.orEmpty().contains("presetId"), "unexpected patch error: ${patchErr.message}")

            val updateErr = assertThrows(IllegalArgumentException::class.java) {
                sanitizeSessionConfigUpdate(raw)
            }
            assertTrue(updateErr.message.orEmpty().contains("presetId"), "unexpected update error: ${updateErr.message}")
        }
    }

    @Test
    fun `sanitizeSessionConfigPatch preserves JsonNull omits absent presetId and trims valid presetId`() {
        val nullCleared = sanitizeSessionConfigPatch(
            JsonObject(mapOf("presetId" to JsonNull)),
            allowWorkspaceId = false,
        )
        assertEquals(JsonNull, nullCleared["presetId"])

        val omitted = sanitizeSessionConfigPatch(
            JsonObject(mapOf("regexEnabled" to JsonPrimitive(false))),
            allowWorkspaceId = false,
        )
        assertFalse("presetId" in omitted)
        assertEquals(JsonPrimitive(false), omitted["regexEnabled"])

        val trimmed = sanitizeSessionConfigPatch(
            JsonObject(mapOf("presetId" to JsonPrimitive("  p-custom  "))),
            allowWorkspaceId = false,
        )
        assertEquals(JsonPrimitive("p-custom"), trimmed["presetId"])
    }

    @Test
    fun `applySparsePatch ignores blank presetId and preserves existing valid preset`() {
        val base = SessionConfig(presetId = "p-custom")
        val afterBlank = base.applySparsePatch(JsonObject(mapOf("presetId" to JsonPrimitive(""))))
        assertEquals("p-custom", afterBlank.presetId)

        val afterWhitespace = base.applySparsePatch(JsonObject(mapOf("presetId" to JsonPrimitive("   "))))
        assertEquals("p-custom", afterWhitespace.presetId)

        val afterNull = base.applySparsePatch(JsonObject(mapOf("presetId" to JsonNull)))
        assertEquals("p-custom", afterNull.presetId)

        val afterTrimmed = base.applySparsePatch(JsonObject(mapOf("presetId" to JsonPrimitive("  p-next  "))))
        assertEquals("p-next", afterTrimmed.presetId)
    }
}

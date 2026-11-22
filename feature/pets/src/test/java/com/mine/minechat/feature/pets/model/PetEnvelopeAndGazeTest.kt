package com.mine.minechat.feature.pets.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PetEnvelopeAndGazeTest {
    @TempDir lateinit var temp: File

    @Test fun `solveWindow keeps body inside window and clampWindowPosition lets action margin overhang`() {
        val envelope = PetEnvelope(
            minX = -1.0f, minY = -1.0f, maxX = 1.0f, maxY = 1.0f,
            canvasW = 2.0f, canvasH = 2.0f,
            bodyMinX = -0.4f, bodyMinY = -0.8f, bodyMaxX = 0.4f, bodyMaxY = 0.8f,
        )
        val fit = envelope.solveWindow(preferredHeight = 400)
        assertEquals(400, fit.height)
        assertEquals(400, fit.width)
        assertTrue(fit.bodyBounds.left > 0)
        assertTrue(fit.bodyBounds.right < fit.width)

        val (leftClampedX, topClampedY) = fit.bodyBounds.clampWindowPosition(-500, -500, 0, 0, 1080, 2400)
        assertEquals(-fit.bodyBounds.left, leftClampedX)
        assertEquals(-fit.bodyBounds.top, topClampedY)

        val (rightClampedX, bottomClampedY) = fit.bodyBounds.clampWindowPosition(2000, 3000, 0, 0, 1080, 2400)
        assertEquals(1080 - fit.bodyBounds.right, rightClampedX)
        assertEquals(2400 - fit.bodyBounds.bottom, bottomClampedY)
    }

    @Test fun `envelope cache round-trips v2 values and invalidates when manifest is newer`() {
        val manifest = File(temp, "demo.model3.json").apply { writeText("{}") }
        val env = PetEnvelope(-0.8f, -1.0f, 0.8f, 1.0f, 2.0f, 2.5f, -0.4f, -0.9f, 0.4f, 0.9f)
        PetEnvelope.saveCache(temp, env)
        val loaded = PetEnvelope.loadCached(temp, manifest)
        assertNotNull(loaded)
        assertEquals(env, loaded)

        manifest.setLastModified(System.currentTimeMillis() + 5_000L)
        assertNull(PetEnvelope.loadCached(temp, manifest))
    }

    @Test fun `gaze maps screen points to normalized directions and ignores zero pseudo-events`() {
        assertNull(PetGaze.direction(0f, 0f, 100, 100, 200, 200, 1080, 2400))
        val center = requireNotNull(PetGaze.direction(200f, 200f, 100, 100, 200, 200, 1080, 2400))
        assertEquals(0f, center.x, 0.001f)
        assertEquals(0f, center.y, 0.001f)

        val topRight = requireNotNull(PetGaze.direction(1080f, 10f, 100, 1000, 200, 200, 1080, 2400))
        assertTrue(topRight.x > 0.9f)
        assertTrue(topRight.y > 0.8f)
    }

    @Test fun `bufferDimensions preserves aspect ratio when capped`() {
        assertEquals(300 to 600, bufferDimensions(300, 600, null))
        assertEquals(256 to 512, bufferDimensions(300, 600, 512))
        assertEquals(384 to 192, bufferDimensions(800, 400, 384))
        assertEquals(200 to 300, bufferDimensions(200, 300, 512))
    }
}

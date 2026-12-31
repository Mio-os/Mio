package com.mine.mio.feature.chat.attachments

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentThumbnailTest {

    // xhdpi = 2px/dp：maxW=160dp(320), maxH=96dp(192), minW=56dp(112), minH=56dp(112)
    private fun resolve(aspect: Float, maxW: Float = 320f, maxH: Float = 192f): IntSize =
        resolveAttachmentThumbnailSize(
            aspectRatio = aspect,
            maxWidthPx = maxW,
            maxHeightPx = maxH,
            minWidthPx = 112f,
            minHeightPx = 112f,
        )

    @Test
    fun square_scales_to_max_height_without_crop() {
        assertEquals(IntSize(192, 192), resolve(1f))
    }

    @Test
    fun standard_portrait_and_landscape_preserve_aspect_within_bounds() {
        assertEquals(IntSize(144, 192), resolve(3f / 4f))
        assertEquals(IntSize(256, 192), resolve(4f / 3f))
        assertEquals(IntSize(320, 180), resolve(16f / 9f))
    }

    @Test
    fun extreme_aspect_ratios_clamp_to_min_edges_for_crop() {
        assertEquals(IntSize(112, 192), resolve(90f / 160f))
        assertEquals(IntSize(112, 192), resolve(40f / 160f))
        assertEquals(IntSize(320, 112), resolve(160f / 40f))
    }

    @Test
    fun narrow_container_cap_overrides_min_floor() {
        assertEquals(IntSize(80, 80), resolve(1f, maxW = 80f, maxH = 192f))
    }

    @Test
    fun invalid_aspect_falls_back_to_square() {
        assertEquals(IntSize(192, 192), resolve(0f))
        assertEquals(IntSize(192, 192), resolve(Float.NaN))
        assertEquals(IntSize(192, 192), resolve(-2f))
    }
}

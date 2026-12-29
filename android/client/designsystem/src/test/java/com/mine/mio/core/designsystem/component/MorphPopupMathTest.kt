package com.mine.mio.core.designsystem.component

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import com.mine.mio.core.designsystem.theme.style.DesignSystemTestFixtures
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MorphPopupMathTest {

    private val viewport = IntSize(1080, 2400)
    private val menuSize = IntSize(400, 320)

    @Test
    fun `top-right anchor aligns menu right edge and places below anchor`() {
        val anchor = Rect(left = 960f, top = 120f, right = 1040f, bottom = 200f)
        val target = computeMorphPopupTargetRect(anchor, menuSize, viewport, marginPx = 24f, gapPx = 12f)
        assertEquals(anchor.right, target.right, 0.01f)
        assertEquals(anchor.bottom + 12f, target.top, 0.01f)
        assertEquals(400f, target.width, 0.01f)
        assertEquals(320f, target.height, 0.01f)
    }

    @Test
    fun `bottom-left anchor flips menu above anchor and aligns left edge`() {
        val anchor = Rect(left = 40f, top = 2240f, right = 120f, bottom = 2320f)
        val target = computeMorphPopupTargetRect(anchor, menuSize, viewport, marginPx = 24f, gapPx = 12f)
        assertEquals(anchor.left, target.left, 0.01f)
        assertEquals(anchor.top - 12f, target.bottom, 0.01f)
    }

    @Test
    fun `anchor raised by keyboard stays above anchor when ime inset or preferAbove is set`() {
        val anchorAboveIme = Rect(left = 340f, top = 1360f, right = 740f, bottom = 1440f)
        val targetPreferAbove = computeMorphPopupTargetRect(
            anchor = anchorAboveIme,
            contentSize = menuSize,
            viewport = viewport,
            marginPx = 24f,
            gapPx = 12f,
            alignment = MorphPopupAlignment.CenterHorizontal,
            bottomInsetPx = 900f,
            preferAbove = true,
        )
        assertEquals(anchorAboveIme.top - 12f, targetPreferAbove.bottom, 0.01f)

        val targetImeOnly = computeMorphPopupTargetRect(
            anchor = anchorAboveIme,
            contentSize = menuSize,
            viewport = viewport,
            marginPx = 24f,
            gapPx = 12f,
            bottomInsetPx = 900f,
            preferAbove = false,
        )
        assertEquals(anchorAboveIme.top - 12f, targetImeOnly.bottom, 0.01f)
    }

    @Test
    fun `morph frame at 0 uses min ratio scale and keeps trigger visible`() {
        val anchor = Rect(left = 960f, top = 120f, right = 1040f, bottom = 200f)
        val target = computeMorphPopupTargetRect(anchor, menuSize, viewport, marginPx = 24f, gapPx = 12f)
        val frame = computeMorphPopupFrame(
            anchor = anchor,
            target = target,
            contentSize = menuSize,
            progress = 0f,
            anchorCornerPx = 40f,
            targetCornerPx = 36f,
        )
        assertEquals(anchor.left, frame.left, 0.01f)
        assertEquals(anchor.top, frame.top, 0.01f)
        assertEquals(minOf(80f / 400f, 80f / 320f), frame.scale, 0.001f)
        assertEquals(1f, frame.triggerAlpha, 0.001f)
        assertEquals(0f, frame.contentAlpha, 0.001f)
    }

    @Test
    fun `morph frame at 1 settles cleanly to target rect with scale 1`() {
        val anchor = Rect(left = 960f, top = 120f, right = 1040f, bottom = 200f)
        val target = computeMorphPopupTargetRect(anchor, menuSize, viewport, marginPx = 24f, gapPx = 12f)
        val frame = computeMorphPopupFrame(
            anchor = anchor,
            target = target,
            contentSize = menuSize,
            progress = 1f,
            anchorCornerPx = 40f,
            targetCornerPx = 36f,
        )
        assertEquals(target.left, frame.left, 0.01f)
        assertEquals(target.top, frame.top, 0.01f)
        assertEquals(target.right, frame.right, 0.01f)
        assertEquals(target.bottom, frame.bottom, 0.01f)
        assertEquals(1f, frame.scale, 0.0001f)
        assertEquals(target.left, frame.translateX, 0.01f)
        assertEquals(target.top, frame.translateY, 0.01f)
        assertEquals(0f, frame.triggerAlpha, 0.001f)
        assertEquals(1f, frame.contentAlpha, 0.001f)
        assertTrue(frame.cornerRadius > 0f)
    }

    @Test
    fun `bottom pill to fullscreen page morphs cleanly and reaches identity at 1`() {
        val pill = Rect(left = 360f, top = 2200f, right = 720f, bottom = 2296f)
        val screen = Rect(0f, 0f, 1080f, 2400f)
        val screenSize = IntSize(1080, 2400)

        val start = computeMorphPopupFrame(pill, screen, screenSize, progress = 0f, anchorCornerPx = 48f, targetCornerPx = 0f)
        assertEquals(pill.left, start.left, 0.01f)
        assertEquals(pill.top, start.top, 0.01f)
        assertEquals(0.05f, start.scale, 0.001f)

        val early = computeMorphPopupFrame(pill, screen, screenSize, progress = 0.2f, anchorCornerPx = 48f, targetCornerPx = 0f)
        assertEquals(1f, early.surfaceAlpha, 0.001f)

        val end = computeMorphPopupFrame(pill, screen, screenSize, progress = 1f, anchorCornerPx = 48f, targetCornerPx = 0f)
        assertEquals(0f, end.left, 0.01f)
        assertEquals(0f, end.top, 0.01f)
        assertEquals(1f, end.scale, 0.0001f)
        assertEquals(0f, end.translateX, 0.01f)
        assertEquals(0f, end.translateY, 0.01f)
        assertEquals(0f, end.cornerRadius, 0.01f)
    }

    @Test
    fun `progress above 1 clamps strictly to target bounds without overshoot`() {
        val anchor = Rect(left = 960f, top = 120f, right = 1040f, bottom = 200f)
        val target = computeMorphPopupTargetRect(anchor, menuSize, viewport, marginPx = 24f, gapPx = 12f)
        val frame = computeMorphPopupFrame(
            anchor = anchor,
            target = target,
            contentSize = menuSize,
            progress = 1.05f,
            anchorCornerPx = 40f,
            targetCornerPx = 36f,
        )
        assertEquals(target.left, frame.left, 0.01f)
        assertEquals(target.top, frame.top, 0.01f)
        assertEquals(target.right, frame.right, 0.01f)
        assertEquals(target.bottom, frame.bottom, 0.01f)
        assertEquals(1f, frame.scale, 0.0001f)
    }

    @Test
    fun `fullscreen morph spring preset is slower than popup preset and matches content alpha helper`() {
        val popupOpen = ContainerMorphPreset.Popup.openDurationMillis()
        val fullOpen = ContainerMorphPreset.FullScreen.openDurationMillis()
        val fullClose = ContainerMorphPreset.FullScreen.closeDurationMillis()
        assertTrue("fullOpen=$fullOpen should be in 360..480ms", fullOpen in 360..480)
        assertTrue("fullClose=$fullClose should be in 320..440ms", fullClose in 320..440)
        assertTrue("fullOpen=$fullOpen should be slower than fullClose=$fullClose", fullOpen > fullClose)
        assertTrue("fullOpen=$fullOpen should be slower than popupOpen=$popupOpen", fullOpen > popupOpen)

        val anchor = Rect(left = 360f, top = 2200f, right = 720f, bottom = 2296f)
        val screen = Rect(0f, 0f, 1080f, 2400f)
        val mid = computeMorphPopupFrame(anchor, screen, IntSize(1080, 2400), progress = 0.42f, anchorCornerPx = 48f, targetCornerPx = 0f)
        assertEquals(computeMorphContentAlpha(0.42f), mid.contentAlpha, 0.0001f)
    }

    @Test
    fun `sharp zero corner geometry keeps cornerRadius strictly 0 across all progress values and respects motion specs`() {
        val anchor = Rect(left = 360f, top = 2200f, right = 720f, bottom = 2296f)
        val target = Rect(0f, 0f, 1080f, 2400f)
        for (p in listOf(0f, 0.1f, 0.5f, 0.9f, 1f)) {
            val frame = computeMorphPopupFrame(
                anchor = anchor,
                target = target,
                contentSize = IntSize(1080, 2400),
                progress = p,
                anchorCornerPx = 0f,
                targetCornerPx = 0f,
            )
            assertEquals("sharp frame at p=$p must keep cornerRadius == 0f", 0f, frame.cornerRadius, 0.0001f)
        }

        val instantMotion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Instant)
        val steppedMotion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Stepped)
        val smoothMotion = DesignSystemTestFixtures.fakeMotion(paradigm = MotionParadigm.Smooth)
        for (preset in ContainerMorphPreset.entries) {
            assertTrue(preset.openSpec(instantMotion, reducedMotion = false) is SnapSpec<*>)
            assertTrue(preset.closeSpec(instantMotion, reducedMotion = false) is SnapSpec<*>)
            assertTrue(preset.openSpec(smoothMotion, reducedMotion = true) is SnapSpec<*>)
            assertTrue(preset.closeSpec(smoothMotion, reducedMotion = true) is SnapSpec<*>)
            assertTrue(preset.openSpec(steppedMotion, reducedMotion = false) is TweenSpec<*>)
            assertTrue(preset.closeSpec(steppedMotion, reducedMotion = false) is TweenSpec<*>)
        }
    }
}

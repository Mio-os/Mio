package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ExpansionReadiness
import com.mine.mio.core.contentui.component.LocalExpansionReadiness
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h800dp-mdpi")
class ImageExpansionReadinessTest {
    @get:Rule val compose = createComposeRule()

    @Test fun decodeDeliversTheSameNaturalHeightInManualAndOrdinaryEntries() {
        val scope = ExpansionReadiness()
        val manual = Sample()
        val ordinary = Sample()
        compose.setContent {
            Box {
                CompositionLocalProvider(LocalExpansionReadiness provides listOf(scope)) { ImageSample(manual) }
                ImageSample(ordinary)
            }
        }
        compose.waitForIdle()
        assertFalse("A placeholder with no dimensions is not completed content", scope.ready)
        assertEquals(200, manual.height)
        assertEquals(manual.height, ordinary.height)
        compose.runOnIdle { scope.seal() }
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread {
                manual.presentation.loaded(SizedPainter(100f, 200f))
                ordinary.presentation.loaded(SizedPainter(100f, 200f))
            }
            // Apply the decoded target before advancing its animation clock.
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(180)
            compose.waitForIdle()
            assertTrue("Natural aspect animation must actually grow the image", manual.height > 200)
            assertTrue(manual.height < 600)
            assertEquals(manual.height, ordinary.height)
            assertFalse("Decoded bytes cannot finalize an intermediate animated height", scope.ready)
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            assertTrue(scope.ready)
            assertEquals(600, manual.height)
            assertEquals(manual.height, ordinary.height)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun dimensionsAlreadyKnownDeliverTheirNaturalHeightWithoutWaitingForDownload() {
        val scope = ExpansionReadiness()
        val sample = Sample()
        compose.setContent {
            CompositionLocalProvider(LocalExpansionReadiness provides listOf(scope)) {
                ImageSample(sample, knownAspect = 0.5f)
            }
        }
        compose.waitForIdle()
        assertTrue(scope.ready)
        assertFalse("No decoded callback was needed", sample.presentation.completed)
        assertEquals(600, sample.height)
    }

    @Test fun actualFailureCompletesTheInitialDisplayWithoutInventingDimensions() {
        val scope = ExpansionReadiness()
        val sample = Sample()
        compose.setContent {
            CompositionLocalProvider(LocalExpansionReadiness provides listOf(scope)) { ImageSample(sample) }
        }
        compose.waitForIdle()
        assertFalse(scope.ready)
        compose.runOnIdle { scope.seal(); sample.presentation.failed() }
        compose.waitForIdle()
        assertTrue(scope.ready)
        assertEquals(null, sample.presentation.decodedAspect)
        assertEquals(200, sample.height)
    }

    @Composable
    private fun ImageSample(sample: Sample, knownAspect: Float? = null) {
        val presentation = rememberImagePresentation(sample)
        val aspect = knownAspect ?: presentation.decodedAspect ?: 1.5f
        val display by rememberImageAspect(aspect, animate = true)
        presentation.ReportExpansion(sample, hasDimensions = knownAspect != null,
            failed = false, geometrySettled = display == aspect)
        SideEffect { sample.presentation = presentation }
        Box(Modifier.width(300.dp).aspectRatio(display).onSizeChanged { sample.height = it.height })
    }

    private class Sample {
        lateinit var presentation: ImagePresentation
        var height = 0
    }

    private class SizedPainter(width: Float, height: Float) : Painter() {
        override val intrinsicSize = Size(width, height)
        override fun DrawScope.onDraw() = Unit
    }
}

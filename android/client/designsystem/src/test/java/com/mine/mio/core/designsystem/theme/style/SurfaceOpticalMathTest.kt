package com.mine.mio.core.designsystem.theme.style

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SurfaceOpticalMathTest {

    @Test
    fun continuousRoundedCornerShapeCreatesValidClosedOutlineAcrossSizes() {
        val density = Density(2f)
        val shape = ContinuousRoundedCornerShape(16.dp)
        val normal = shape.createOutline(Size(200f, 100f), LayoutDirection.Ltr, density)
        assertTrue(normal is Outline.Generic)

        val tiny = shape.createOutline(Size(10f, 10f), LayoutDirection.Rtl, density)
        assertTrue(tiny is Outline.Generic)

        val zero = ContinuousRoundedCornerShape(0.dp).createOutline(Size(100f, 100f), LayoutDirection.Ltr, density)
        assertTrue(zero is Outline.Rectangle)
    }
}

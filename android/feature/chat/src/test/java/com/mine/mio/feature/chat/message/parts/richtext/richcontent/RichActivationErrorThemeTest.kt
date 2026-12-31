package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.renderengine.latex.LatexFormula
import com.mine.mio.core.renderengine.latex.LatexRenderMemoryGate
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RichActivationErrorThemeTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun setUp() {
        LatexRenderMemoryGate.clear()
    }

    @After
    fun tearDown() {
        LatexRenderMemoryGate.clear()
    }

    @Test
    fun wrapMermaidDocumentUsesDynamicErrorColorFromLightThemeVariables() {
        val customError = Color(0xFFFF5599)
        val vars = MermaidThemeVariables.from(lightColorScheme(error = customError), dark = false)
        val doc = wrapMermaidDocument("graph LR\n  A-->B", "default", vars)

        val errRule = Regex("#err\\{([^}]*)\\}").find(doc)?.groupValues?.get(1)
        assertNotNull("Generated HTML must declare #err CSS rule", errRule)
        val css = errRule!!
        assertFalse(
            "Mermaid #err CSS must not hardcode #b3261e when theme error color is provided: $css",
            css.contains("#b3261e", ignoreCase = true),
        )
        assertTrue(
            "Mermaid #err CSS must reflect custom theme error hex #ff5599: $css",
            css.contains("#ff5599", ignoreCase = true),
        )
    }

    @Test
    fun wrapMermaidDocumentUsesDynamicErrorColorFromDarkThemeVariables() {
        val darkCustomError = Color(0xFF88CCAA)
        val vars = MermaidThemeVariables.from(darkColorScheme(error = darkCustomError), dark = true)
        val doc = wrapMermaidDocument("graph LR\n  A-->B", "dark", vars)

        val errRule = Regex("#err\\{([^}]*)\\}").find(doc)?.groupValues?.get(1)
        assertNotNull("Generated HTML must declare #err CSS rule", errRule)
        val css = errRule!!
        assertFalse(
            "Mermaid #err CSS must not hardcode #b3261e in dark theme: $css",
            css.contains("#b3261e", ignoreCase = true),
        )
        assertTrue(
            "Mermaid #err CSS must reflect dark theme error hex #88ccaa: $css",
            css.contains("#88ccaa", ignoreCase = true),
        )
    }

    @Test
    fun wrapMermaidDocumentRejectsMissingOrMalformedErrorBkgColor() {
        assertThrows(IllegalArgumentException::class.java) {
            wrapMermaidDocument("graph LR\n  A-->B", "default", mapOf("primaryColor" to "#123456"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            wrapMermaidDocument("graph LR\n  A-->B", "default", mapOf("errorBkgColor" to "not-a-hex"))
        }
    }

    @Test
    fun latexFormulaDefaultColorFollowsLocalContentColorOnDarkSurface() {
        val targetContentColor = Color(0xFFEDEAE3)
        // Medium slate background clearly separated from both Color.Black (#000000) and #EDEAE3.
        val slateBg = Color(0xFF2B3A4A)

        compose.setContent {
            CompositionLocalProvider(LocalContentColor provides targetContentColor) {
                Box(
                    modifier = Modifier
                        .background(slateBg)
                        .padding(16.dp)
                        .testTag("latex-formula-host"),
                ) {
                    LatexFormula(
                        latex = "x + y = z",
                        fontSize = 28.sp,
                    )
                }
            }
        }

        compose.waitUntil(5_000) {
            val bmp = compose.onNodeWithTag("latex-formula-host").captureToImage().asAndroidBitmap()
            countNonSlatePixels(bmp) > 20
        }

        val bmp = compose.onNodeWithTag("latex-formula-host").captureToImage().asAndroidBitmap()
        val (lightPixels, blackPixels) = countLightAndBlackPixels(bmp)
        assertTrue(
            "LatexFormula default color must follow LocalContentColor ($targetContentColor) instead of hardcoded Color.Black " +
                "(lightPixels=$lightPixels, blackPixels=$blackPixels)",
            lightPixels > 20 && blackPixels == 0,
        )
    }

    private fun countNonSlatePixels(bmp: Bitmap): Int {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        var nonBg = 0
        for (px in pixels) {
            val r = AndroidColor.red(px)
            val g = AndroidColor.green(px)
            val b = AndroidColor.blue(px)
            if (abs(r - BG_R) > 8 || abs(g - BG_G) > 8 || abs(b - BG_B) > 8) {
                nonBg++
            }
        }
        return nonBg
    }

    private fun countLightAndBlackPixels(bmp: Bitmap): Pair<Int, Int> {
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        var light = 0
        var black = 0
        for (px in pixels) {
            val r = AndroidColor.red(px)
            val g = AndroidColor.green(px)
            val b = AndroidColor.blue(px)
            if (r > 180 && g > 175 && b > 165) light++
            if (r < 30 && g < 45 && b < 60) black++
        }
        return light to black
    }

    private companion object {
        const val BG_R = 0x2B
        const val BG_G = 0x3A
        const val BG_B = 0x4A
    }
}

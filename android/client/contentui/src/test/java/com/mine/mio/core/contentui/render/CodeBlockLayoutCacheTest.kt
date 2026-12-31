package com.mine.mio.core.contentui.render

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodeBlockLayoutCacheTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun codeBlockCacheReusesPooledTextMeasurerAndDeduplicatesConcurrentPrewarms() = runBlocking {
        ParagraphLayoutCache.clear()
        CodeBlockLayoutCache.clear()
        CodeBlockLayoutCache.resetMeasureCountForTest()

        lateinit var density: Density
        lateinit var layoutDirection: LayoutDirection
        lateinit var fontResolver: FontFamily.Resolver
        lateinit var colors: CodeHighlightColors

        compose.setContent {
            MioTheme {
                val d = LocalDensity.current
                val dir = LocalLayoutDirection.current
                val resolver = LocalFontFamilyResolver.current
                val c = MaterialTheme.codeHighlightColors
                SideEffect {
                    density = d
                    layoutDirection = dir
                    fontResolver = resolver
                    colors = c
                }
            }
        }
        compose.waitForIdle()

        val snippet = (1..25).joinToString("\n") { "fun compute$it(x: Int): Int = x * $it" }
        val source = MarkdownCodeSource("kotlin", snippet)
        val key = CodeBlockLayoutKey(
            language = source.language,
            preview = source.preview,
            colors = colors,
            primaryColor = Color.White,
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection,
            fontFamilyResolver = fontResolver,
        )

        // 8 concurrent prewarm calls for the exact same key must collapse into 1 single-flight build.
        val results = (1..8).map {
            async(Dispatchers.Default) {
                CodeBlockLayoutCache.prewarm(
                    key = key,
                    lines = source.previewLines,
                    fontSize = CodeFontSize,
                    lineHeight = CodeLineHeight,
                    density = density,
                )
            }
        }.awaitAll()

        val first = results.first()
        for (res in results) {
            assertSame("All concurrent prewarm callers must receive the single-flight result", first, res)
        }
        assertEquals("Single-flight prewarm must measure exactly once", 1, CodeBlockLayoutCache.measureCountForTest())

        // Subsequent main-thread getOrMeasure hits the pre-warmed cache with 0 extra measurements.
        val hit = CodeBlockLayoutCache.getOrMeasure(
            key = key,
            lines = source.previewLines,
            fontSize = CodeFontSize,
            lineHeight = CodeLineHeight,
            density = density,
        )
        assertSame(first, hit)
        assertEquals(1, CodeBlockLayoutCache.measureCountForTest())

        // Measuring additional distinct code blocks must keep ParagraphLayoutCache measurer pool at 1 (no per-miss allocation).
        repeat(4) { idx ->
            val otherSource = MarkdownCodeSource("python", "def fn_$idx(v):\n    return v + $idx")
            val otherKey = key.copy(language = otherSource.language, preview = otherSource.preview)
            val built = CodeBlockLayoutCache.getOrMeasure(
                key = otherKey,
                lines = otherSource.previewLines,
                fontSize = CodeFontSize,
                lineHeight = CodeLineHeight,
                density = density,
            )
            assertNotNull(built.layout)
        }
        assertEquals(
            "CodeBlockLayoutCache must reuse ParagraphLayoutCache pooled TextMeasurer instead of allocating per miss",
            1,
            ParagraphLayoutCache.measurerCacheSizeForTest(),
        )
    }
}

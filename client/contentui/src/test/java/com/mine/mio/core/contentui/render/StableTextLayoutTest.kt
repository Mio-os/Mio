package com.mine.mio.core.contentui.render

import android.app.Application
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StableTextLayoutTest {
    private val style = TextStyle(fontSize = 16.sp, lineHeight = 24.sp)
    private fun measurer() = TextMeasurer(createFontFamilyResolver(RuntimeEnvironment.getApplication()),
        Density(1f), LayoutDirection.Ltr, 32)

    @Test fun stablePiecesReuseRealLineBoundariesAndKeepTheTailBounded() {
        val measurer = measurer()
        for (unit in listOf("正文 mixed words 123，", "עברית العربية English 123 ", "emoji 😀 family 👨‍👩‍👧‍👦 ", "line\r\n第二行\n")) {
            val source = AnnotatedString(unit.repeat(350))
            val model = StableTextLayout.empty.extend(source, measurer, style, 320, emptyMap())
            assertTrue(model.sealed.isNotEmpty())
            assertTrue(model.tail.text.length <= 2048)
            val full = measurer.measure(source, style, constraints = Constraints(maxWidth = 320))
            val starts = (0 until full.lineCount).map { full.getLineStart(it) }.toSet()
            (model.sealed + model.tail).forEach { piece ->
                assertTrue("${piece.start} must be a real line boundary", piece.start in starts)
                assertEquals(source.text.substring(piece.start, piece.start + piece.text.length), piece.text.text)
            }
            val grown = model.extend(source + AnnotatedString(" append"), measurer, style, 320, emptyMap())
            model.sealed.indices.forEach { assertSame(model.sealed[it], grown.sealed[it]) }
        }
    }

    @Test fun changedAnnotationsCannotReuseEarlierClickableOrStyledPieces() {
        val measurer = measurer()
        val text = "linked words ".repeat(500)
        fun linked(url: String) = AnnotatedString.Builder(text).apply {
            addLink(LinkAnnotation.Url(url), 0, 200)
        }.toAnnotatedString()
        val first = StableTextLayout.empty.extend(linked("https://a.example"), measurer, style, 320, emptyMap())
        val changed = first.extend(linked("https://b.example"), measurer, style, 320, emptyMap())
        assertNotSame(first.sealed.first(), changed.sealed.first())
        val colored = AnnotatedString(text, SpanStyle(color = androidx.compose.ui.graphics.Color.Red))
        val restyled = first.extend(colored, measurer, style, 320, emptyMap())
        assertNotSame(first.sealed.first(), restyled.sealed.first())
    }
}

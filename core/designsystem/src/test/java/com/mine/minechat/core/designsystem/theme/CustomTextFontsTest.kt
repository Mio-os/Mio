package com.mine.minechat.core.designsystem.theme

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomTextFontsTest {
    @get:Rule val files = TemporaryFolder()

    // 自制微型字体：TTF 三角形覆盖 A1L你𠀀，「我」为空；CFF OTF 方块覆盖 A12你我世，「卜」为空。
    private val latinFile by lazy { copyFixture("LatinSlotFixture.ttf") }
    private val cjkFile by lazy { copyFixture("CjkSlotFixture.otf") }

    @Test
    fun `single slot uses every visible glyph and leaves unsupported glyphs to the system`() {
        for ((latin, cjk) in listOf(latinFile to "", "" to latinFile)) {
            val fonts = resolveCustomFonts(latin, cjk)
            for ((sample, expected) in listOf(
                "A1你" to listOf(true, true, true),
                "A1他" to listOf(true, true, false),
                "B3你" to listOf(false, false, true),
                "B3他" to listOf(false, false, false),
            )) {
                val result = fonts.applyTo(AnnotatedString(sample))
                assertEquals(sample, expected, sample.indices.map { result.familyAt(it) != null })
            }
        }
    }

    @Test
    fun `both slots prefer their own script and fall through per character`() {
        val result = resolveCustomFonts(latinFile, cjkFile).applyTo(AnnotatedString("L世A1你我2他𠀀"))
        val latin = result.familyAt(0)
        val cjk = result.familyAt(1)
        assertNotNull(latin)
        assertNotNull(cjk)
        assertNotEquals(latin, cjk)
        assertEquals(
            listOf(latin, cjk, latin, latin, cjk, cjk, cjk, null, latin, latin),
            result.text.indices.map { result.familyAt(it) },
        )
    }

    @Test
    fun `a mapped glyph without ink falls through to the other font or the system`() {
        val both = resolveCustomFonts(cjkFile, latinFile).applyTo(AnnotatedString("世我卜你L"))
        assertNotNull(both.familyAt(0))
        assertEquals(both.familyAt(0), both.familyAt(1))
        assertNull(both.familyAt(2))
        assertEquals(both.familyAt(4), both.familyAt(3))
        assertNotEquals(both.familyAt(0), both.familyAt(3))

        val latinOnly = resolveCustomFonts(latinFile, "").applyTo(AnnotatedString("我"))
        assertNull(latinOnly.familyAt(0))
    }

    @Test
    fun `explicit code font and link annotations survive font application`() {
        val link = LinkAnnotation.Url("https://example.com")
        val source = buildAnnotatedString {
            withLink(link) { append("A你") }
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)) {
                append("A你")
            }
            addStringAnnotation("message", "sample", 0, length)
        }
        val result = resolveCustomFonts(latinFile, cjkFile).applyTo(source)
        assertEquals(source.text, result.text)
        assertEquals(source.getLinkAnnotations(0, 4), result.getLinkAnnotations(0, 4))
        assertEquals(source.getStringAnnotations(0, 4), result.getStringAnnotations(0, 4))
        assertNotEquals(result.familyAt(0), result.familyAt(1))
        for (index in 2..3) {
            assertEquals(FontFamily.Monospace, result.familyAt(index))
        }
        assertEquals(source.spanStyles.single(), result.spanStyles.single { it.item.fontWeight == FontWeight.Bold })
    }

    private fun copyFixture(name: String): String {
        val target = files.newFile(name)
        requireNotNull(javaClass.getResourceAsStream("/font-fixtures/$name")).use { input ->
            target.outputStream().use(input::copyTo)
        }
        return target.absolutePath
    }

    private fun AnnotatedString.familyAt(index: Int): FontFamily? =
        spanStyles.lastOrNull { index in it.start until it.end && it.item.fontFamily != null }?.item?.fontFamily
}

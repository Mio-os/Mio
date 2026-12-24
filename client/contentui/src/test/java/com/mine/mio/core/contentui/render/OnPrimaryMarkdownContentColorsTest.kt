package com.mine.mio.core.contentui.render

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.PresetThemes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// 强调色实底容器（如 iOS 液态玻璃用户气泡）Markdown 高亮对比度与缓存键隔离回归单测（纯 JVM）。
class OnPrimaryMarkdownContentColorsTest {

    @Test
    fun `全预设主题明暗双态下 onPrimaryMarkdownContentColors 与 primary 底色均保持高对比且不冲突`() {
        val nodes = listOf(
            InlineNode.Link("https://example.com", listOf(InlineNode.Text("example.com"))),
            InlineNode.Text(" "),
            InlineNode.CodeSpan("code"),
        )
        for (preset in PresetThemes) {
            for (dark in listOf(false, true)) {
                val scheme = preset.getColorScheme(dark)
                val colors = onPrimaryMarkdownContentColors(scheme)

                assertNotEquals(scheme.primary, colors.link, "${preset.id}/dark=$dark link collided with primary")
                assertEquals(scheme.onPrimary, colors.link)
                assertTrue(
                    wcagContrast(colors.link, scheme.primary) >= 3.0,
                    "${preset.id}/dark=$dark link contrast too low (actual=${wcagContrast(colors.link, scheme.primary)})",
                )
                assertNotEquals(scheme.primary, colors.inlineCode)
                assertEquals(scheme.onPrimary, colors.inlineCode)
                assertTrue(
                    wcagContrast(colors.inlineCode, scheme.primary) >= 3.0,
                    "${preset.id}/dark=$dark inlineCode contrast too low (actual=${wcagContrast(colors.inlineCode, scheme.primary)})",
                )
                assertNotEquals(Color.Unspecified, colors.inlineCodeBackground)
                assertNotEquals(scheme.primary, colors.divider)
                assertNotEquals(scheme.primary, colors.listBullet)
                assertNotEquals(scheme.primary, colors.quoteBar)
                assertNotEquals(scheme.primary, colors.quoteText)
                assertNotEquals(scheme.primary, colors.tableBorder)

                val rendered = buildRenderedParagraph(
                    nodes = nodes,
                    colorScheme = scheme,
                    textStyle = TextStyle.Default,
                    htmlEnabled = false,
                    backgroundLuminance = colors.surfaceLuminance,
                    latexMeasurer = null,
                    contentColor = scheme.onPrimary,
                    contentColors = colors,
                )
                val linkSpan = rendered.text.spanStyles.first { it.start == 0 }.item
                val codeSpan = rendered.text.spanStyles.last().item
                assertEquals(scheme.onPrimary, linkSpan.color)
                assertEquals(scheme.onPrimary, codeSpan.color)
                assertEquals(colors.inlineCodeBackground, codeSpan.background)
            }
        }
    }

    @Test
    fun `InlineCacheKey 严格隔离常规气泡与强调色用户气泡，杜绝同内容串色缓存命中`() {
        val scheme = PresetThemes.first().getColorScheme(dark = false)
        val nodes = listOf(
            InlineNode.Link("https://example.com", listOf(InlineNode.Text("Link"))),
            InlineNode.CodeSpan("cmd"),
        )
        val neutralEnv = ParagraphEnvironment(
            colors = scheme,
            style = TextStyle.Default,
            color = scheme.onSurface,
            math = null,
            fonts = CustomTextFonts.System,
            html = false,
            contentColors = defaultMarkdownContentColors(scheme),
        )
        val accentEnv = ParagraphEnvironment(
            colors = scheme,
            style = TextStyle.Default,
            color = scheme.onPrimary,
            math = null,
            fonts = CustomTextFonts.System,
            html = false,
            contentColors = onPrimaryMarkdownContentColors(scheme),
        )
        assertNotEquals(neutralEnv.key(nodes), accentEnv.key(nodes))

        // 即使 contentColor 意外一致，inlineCodeBackground / linkColor 差异也必须产生不同缓存键
        val sameFgAccentEnv = accentEnv.copy(color = scheme.onSurface)
        assertNotEquals(neutralEnv.key(nodes), sameFgAccentEnv.key(nodes))
    }

    @Test
    fun `SettledProseRun 合批路径同样遵守 onPrimaryMarkdownContentColors 的链接、引用与列表圆点配色`() {
        val scheme = PresetThemes.first().getColorScheme(dark = false)
        val accentColors = onPrimaryMarkdownContentColors(scheme)
        val entries = listOf(
            FlattenedProseEntry.Text(
                inlines = listOf(InlineNode.Link("https://mio.dev", listOf(InlineNode.Text("mio.dev")))),
                bullet = "• ",
                charCount = 7,
                gapBeforeDp = 0f,
                hasLinks = true,
            ),
            FlattenedProseEntry.Text(
                inlines = listOf(InlineNode.Text("quoted line")),
                charCount = 11,
                gapBeforeDp = 8f,
                quoteDepth = 1,
            ),
        )
        val prepared = buildPreparedProseRun(
            entries = entries,
            colorScheme = scheme,
            typography = Typography(),
            baseStyle = TextStyle.Default,
            resolvedColor = scheme.onPrimary,
            linkColor = accentColors.listBullet,
            bodyFonts = CustomTextFonts.System,
            htmlEnabled = false,
            latexMeasurer = null,
            contentColors = accentColors,
        )
        val linkEntry = prepared.entries[0] as PreparedProseEntry.Text
        val quoteEntry = prepared.entries[1] as PreparedProseEntry.Text
        assertEquals(accentColors.listBullet, linkEntry.bulletColor)
        assertEquals(scheme.onPrimary, linkEntry.text.spanStyles.first().item.color)
        assertEquals(accentColors.quoteText, quoteEntry.color)
    }

    @Test
    fun `HTML 写死与气泡同色系文字落在 primary 气泡上时按 surfaceLuminance 自动提亮`() {
        val darkBluePrimary = Color(0xFF0057D9)
        val sameHueBlue = 0xFF0048C0L
        val scheme = PresetThemes.first().getColorScheme(dark = false).copy(primary = darkBluePrimary, onPrimary = Color.White)
        val colors = onPrimaryMarkdownContentColors(scheme)
        val nodes = listOf(
            InlineNode.StyledSpan(
                style = InlineStyleSpec(colorArgb = sameHueBlue),
                children = listOf(InlineNode.Text("SameHueBlue")),
            ),
        )
        val rendered = buildRenderedParagraph(
            nodes = nodes,
            colorScheme = scheme,
            textStyle = TextStyle.Default,
            htmlEnabled = true,
            backgroundLuminance = colors.surfaceLuminance,
            latexMeasurer = null,
            contentColor = scheme.onPrimary,
            contentColors = colors,
        )
        val resolvedColor = rendered.text.spanStyles.first().item.color
        assertNotEquals(Color(sameHueBlue), resolvedColor)
        assertTrue(wcagContrast(resolvedColor, darkBluePrimary) >= 1.8)
    }

    private fun wcagContrast(a: Color, b: Color): Double {
        val la = wcagLuminance(a)
        val lb = wcagLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun wcagLuminance(c: Color): Double {
        fun channel(v: Float): Double {
            val s = v.coerceIn(0f, 1f).toDouble()
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
    }
}

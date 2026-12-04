package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.InlineStyleSpec
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.codeHighlightColors
import com.mine.mio.core.renderengine.latex.LatexEnvironment
import com.mine.mio.core.renderengine.latex.rememberLatexEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderWeightReductionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun shortTextUsesLightweightPathAndReportsMeasurement() {
        val measured = mutableListOf<Int>()
        val observer = object : TextWorkObserver {
            override fun measured(start: Int) { measured += start }
            override fun recorded(start: Int) {}
        }
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(LocalTextWorkObserver provides observer) {
                    Box(Modifier.width(320.dp)) {
                        StableText(AnnotatedString("短标题与短正文"), TextStyle(fontSize = 15.sp, lineHeight = 22.sp))
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("短标题与短正文").fetchSemanticsNodes().isNotEmpty())
        assertTrue("Short text path should invoke onTextLayout observer", measured.contains(0))
    }

    @Test
    fun streamingShortTextStaysOnLightweightPathWithoutLockingSubcomposeLayout() {
        val measured = mutableListOf<Int>()
        val observer = object : TextWorkObserver {
            override fun measured(start: Int) { measured += start }
            override fun recorded(start: Int) {}
        }
        var text by mutableStateOf("流式短列表项")
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalTextWorkObserver provides observer,
                    LocalCacheableContent provides false,
                ) {
                    Box(Modifier.width(320.dp)) {
                        StableText(AnnotatedString(text), TextStyle(fontSize = 14.sp, lineHeight = 20.sp), cacheable = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { text = "流式短列表项继续追加几个字" }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("流式短列表项继续追加几个字").fetchSemanticsNodes().isNotEmpty())
        assertTrue(measured.all { it == 0 })
    }

    @Test
    fun settledLongTextLayoutIsCachedAcrossRecycle() {
        lateinit var measurer: TextMeasurer
        compose.setContent {
            val tm = rememberTextMeasurer(cacheSize = 16)
            SideEffect { measurer = tm }
        }
        compose.waitForIdle()
        val style = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
        val longText = AnnotatedString("一段用于测试回收复用的长文本内容 abc123 ".repeat(160))
        assertTrue(longText.length > StableTextLayout.Lookahead)
        val first = StableTextLayout.empty.extend(
            text = longText,
            measurer = measurer,
            style = style,
            width = 720,
            inlineContent = emptyMap(),
            cacheable = true,
        )
        assertTrue(first.sealed.isNotEmpty())
        val recycled = StableTextLayout.empty.extend(
            text = longText,
            measurer = measurer,
            style = style,
            width = 720,
            inlineContent = emptyMap(),
            cacheable = true,
        )
        assertSame("Settled long text layout must hit settledCache on recycle", first, recycled)
    }

    @Test
    fun codeSourceEnforcesPreviewCharGuardOnSingleMegaLine() {
        val megaSingleLine = "x".repeat(25_000)
        val source = MarkdownCodeSource(language = "json", code = megaSingleLine)
        assertEquals(1, source.totalLines)
        assertTrue(source.exceedsPreview)
        assertEquals(CodePreviewMaxChars, source.preview.length)
        assertEquals(25_000, source.code.length)

        val normal = MarkdownCodeSource(language = "kotlin", code = "val a = 1\nval b = 2")
        assertFalse(normal.exceedsPreview)
        assertEquals(normal.code, normal.preview)
    }

    @Test
    fun codeViewerSplitsMegaSingleLineWhilePreservingNormalLineGrouping() {
        val source = "val a = 1\nval b = 2\n" + "z".repeat(10_000) + "\nval c = 3"
        val index = CodeLineIndex(source)
        val segments = buildViewerSegments(index)
        // 第 1-2 行合并为 1 段；第 3 行 10,000 字拆成 5 段；第 4 行 1 段
        assertEquals(7, segments.size)
        assertFalse(segments[0].wrapped)
        assertEquals("1\n2", segments[0].gutter)
        for (i in 1..5) {
            assertTrue("Mega line chunk $i must wrap", segments[i].wrapped)
            assertTrue(segments[i].end - segments[i].start <= ViewerMaxSegmentChars)
            assertEquals(if (i == 1) "3" else "", segments[i].gutter)
        }
        assertFalse(segments[6].wrapped)
        assertEquals("4", segments[6].gutter)
    }

    @Test
    fun svgAndImageBlocksComposeWithoutSubcompositionCrash() {
        val svg = DocumentBlock.SvgBlock(
            blockId = "svg-1",
            svgXml = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 100"><rect width="200" height="100" fill="#4f46e5"/></svg>""",
            widthDp = 200f,
            heightDp = 100f,
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(320.dp)) {
                    MarkdownSvgBlock(svg)
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun latexEnvironmentPreservesStableCacheKeyAcrossSeparateMounts() {
        lateinit var envA: LatexEnvironment
        lateinit var envB: LatexEnvironment
        compose.setContent {
            MioTheme {
                val a = rememberLatexEnvironment()
                val b = rememberLatexEnvironment()
                SideEffect {
                    envA = a
                    envB = b
                }
            }
        }
        compose.waitForIdle()
        assertEquals(
            "Separate session mounts under same font epoch must share stable inline-math cacheKey",
            envA.measurer.cacheKey,
            envB.measurer.cacheKey,
        )
    }

    @Test
    fun codePreviewHighlightsSynchronouslyOnFirstFrameAndLanguageFlipWithoutPlainFlicker() {
        val htmlSnippet = "<!DOCTYPE html>\n<html lang=\"zh-CN\"><head><style>.fox{color:#ff5500}</style></head><body><div>hi</div></body></html>"
        var lang by mutableStateOf("plaintext")
        val observedSpanCounts = mutableListOf<Int>()
        compose.setContent {
            MioTheme {
                val colors = MaterialTheme.codeHighlightColors
                val lines = remember(htmlSnippet, lang) { sharedCodeHighlighter.highlightLines(htmlSnippet, lang) }
                val groups = rememberHighlightedLineGroups(lines = lines, colors = colors)
                SideEffect { observedSpanCounts += groups.sumOf { it.text.spanStyles.size } }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { lang = "html" }
        compose.waitForIdle()
        assertTrue(
            "Switching preview snippet to html must highlight synchronously on first frame without uncolored flash: $observedSpanCounts",
            observedSpanCounts.last() > 0,
        )
    }

    @Test
    fun formattedNoMathParagraphRendersColoredSpansOnFirstFrameWithoutLoadingFlash() {
        val nodes = listOf<InlineNode>(
            InlineNode.StyledSpan(
                InlineStyleSpec(colorArgb = 0xFF9B5DE5L),
                listOf(InlineNode.Text("紫色对话")),
            ),
            InlineNode.CodeSpan("N-0031"),
        )
        compose.setContent {
            MioTheme {
                Box(Modifier.width(320.dp)) {
                    InlineParagraphText(nodes = nodes, textAlign = null, htmlEnabled = true)
                }
            }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("加载中…").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("紫色对话N-0031").fetchSemanticsNodes().isNotEmpty())
    }
}

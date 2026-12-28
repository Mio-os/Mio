package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T08 真入口渲染测试：验证 FontSettings.fontSize / fontWeight 与 StylePack.tokens.typography.fontFamily
 * 经 ProvideMioStyleHost -> LocalBodyFonts 真实落入 PlainContentText 与 MarkdownBlocks/MarkdownParagraphText 布局结果。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BodyTypographyConsumptionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun t08_plainAndMarkdownBlocksConsumeBodyFontSizeWeightAndPackFontFamily() {
        val serifPack = StylePackRegistry.Original.copy(
            id = "test_contentui_serif_pack",
            label = "ContentUI Serif",
            tokens = StylePackRegistry.Original.tokens.copy(
                typography = StyleTypographyTokens(
                    fontFamily = FontFamily.Serif,
                    useExpressiveTypography = false,
                ),
            ),
        )
        val paragraphBlock = DocumentBlock.Paragraph(
            blockId = "p1",
            inlines = listOf(InlineNode.Text("Markdown正文段落样本")),
        )
        val headingBlock = DocumentBlock.Heading(
            blockId = "h1",
            level = 1,
            inlines = listOf(InlineNode.Text("一级标题样本")),
        )
        val listBlock = DocumentBlock.ListBlock(
            blockId = "l1",
            ordered = false,
            startNumber = 1,
            tight = true,
            items = listOf(
                ListItemModel(
                    blockId = "li1",
                    ordinal = null,
                    blocks = listOf(
                        DocumentBlock.Paragraph(
                            blockId = "lip1",
                            inlines = listOf(InlineNode.Text("列表正文项样本")),
                        ),
                    ),
                    s1Span = SourceSpan.EMPTY,
                ),
            ),
        )

        try {
            StylePackRegistry.register(serifPack)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(),
                    effectSettings = EffectSettings(styleKitId = serifPack.id),
                    fontSettings = FontSettings(fontSize = 24, fontWeight = 700),
                    isDark = false,
                ) {
                    Column {
                        PlainContentText(
                            text = "纯文本正文样本",
                            modifier = Modifier.testTag("plain_body"),
                        )
                        MarkdownDocumentBlock(block = paragraphBlock, hazeState = null)
                        MarkdownDocumentBlock(block = headingBlock, hazeState = null)
                        MarkdownDocumentBlock(block = listBlock, hazeState = null)
                    }
                }
            }
            compose.waitForIdle()

            val plainLayout = layoutResultOf(compose.onNodeWithTag("plain_body").fetchSemanticsNode())
            assertEquals(24.sp, plainLayout.layoutInput.style.fontSize)
            assertEquals(FontWeight(700), plainLayout.layoutInput.style.fontWeight)
            assertEquals(FontFamily.Serif, plainLayout.layoutInput.style.fontFamily)

            val mdParagraphLayout = layoutResultOf(compose.onNodeWithText("Markdown正文段落样本").fetchSemanticsNode())
            assertEquals(24.sp, mdParagraphLayout.layoutInput.style.fontSize)
            assertEquals(FontWeight(700), mdParagraphLayout.layoutInput.style.fontWeight)
            assertEquals(FontFamily.Serif, mdParagraphLayout.layoutInput.style.fontFamily)

            val listItemLayout = layoutResultOf(compose.onNodeWithText("列表正文项样本").fetchSemanticsNode())
            assertEquals(24.sp, listItemLayout.layoutInput.style.fontSize)
            assertEquals(FontWeight(700), listItemLayout.layoutInput.style.fontWeight)
            assertEquals(FontFamily.Serif, listItemLayout.layoutInput.style.fontFamily)

            val headingLayout = layoutResultOf(compose.onNodeWithText("一级标题样本").fetchSemanticsNode())
            assertTrue(
                "H1 heading must scale proportionally larger than 24.sp body (actual=${headingLayout.layoutInput.style.fontSize})",
                headingLayout.layoutInput.style.fontSize.value > 24f,
            )
            assertEquals(FontFamily.Serif, headingLayout.layoutInput.style.fontFamily)
        } finally {
            StylePackRegistry.unregister(serifPack.id)
        }
    }

    private fun layoutResultOf(node: androidx.compose.ui.semantics.SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val ok = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true
        assertTrue("GetTextLayoutResult failed on node ${node.id}", ok && results.isNotEmpty())
        return results.first()
    }
}

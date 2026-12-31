package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.contentui.document.TableCellModel
import com.mine.mio.core.contentui.document.TableRowModel
import com.mine.mio.core.contentui.document.TextAlignKind
import com.mine.mio.core.color.PresetThemes
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.ProvideMioStyleHost
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import com.mine.mio.core.designsystem.theme.style.StyleTypographyTokens
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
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
 * 经 ProvideMioStyleHost -> LocalBodyFonts 真实落入 PlainContentText、MarkdownBlocks、MarkdownTable、
 * SettledProseRunContent 与 bodySmall 小号正文（等比缩放不破坏 12sp 层级）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BodyTypographyConsumptionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun t08_plainAndMarkdownBlocksConsumeBodyFontSizeWeightAndPackFontFamily() {
        val serifPack = MioOriginalPack.copy(
            id = "test_contentui_serif_pack",
            label = "ContentUI Serif",
            tokens = MioOriginalPack.tokens.copy(
                typography = MioOriginalPack.tokens.typography.copy(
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

    @Test
    fun t08_bodySmallScalesProportionallyWithoutInflatingDefaultSize() {
        var fontSettings by mutableStateOf(FontSettings(fontSize = 16, fontWeight = 400))
        val smallParagraph = DocumentBlock.Paragraph(
            blockId = "small_p",
            inlines = listOf(InlineNode.Text("思考链小号正文样本")),
        )

        compose.setContent {
            ProvideMioStyleHost(
                themeSettings = ThemeSettings(),
                effectSettings = EffectSettings(),
                fontSettings = fontSettings,
                isDark = false,
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                    Column {
                        PlainContentText(
                            text = "小号纯文本样本",
                            modifier = Modifier.testTag("small_plain"),
                        )
                        MarkdownDocumentBlock(block = smallParagraph, hazeState = null)
                    }
                }
            }
        }
        compose.waitForIdle()

        // Default 16sp body must preserve bodySmall = 12sp (never inflate to 16sp)
        val defaultPlain = layoutResultOf(compose.onNodeWithTag("small_plain").fetchSemanticsNode())
        val defaultMd = layoutResultOf(compose.onNodeWithText("思考链小号正文样本").fetchSemanticsNode())
        assertEquals(12.sp, defaultPlain.layoutInput.style.fontSize)
        assertEquals(12.sp, defaultMd.layoutInput.style.fontSize)

        // Scaling user body fontSize 16 -> 24 (1.5x) proportionally scales 12sp -> 18sp
        compose.runOnIdle {
            fontSettings = FontSettings(fontSize = 24, fontWeight = 700)
        }
        compose.waitForIdle()

        val scaledPlain = layoutResultOf(compose.onNodeWithTag("small_plain").fetchSemanticsNode())
        val scaledMd = layoutResultOf(compose.onNodeWithText("思考链小号正文样本").fetchSemanticsNode())
        assertEquals(18.sp, scaledPlain.layoutInput.style.fontSize)
        assertEquals(FontWeight(700), scaledPlain.layoutInput.style.fontWeight)
        assertEquals(18.sp, scaledMd.layoutInput.style.fontSize)
        assertEquals(FontWeight(700), scaledMd.layoutInput.style.fontWeight)
    }

    @Test
    fun t08_markdownTableAndSettledProseRunConsumeBodyFontSizeWeightAndPackFontFamily() {
        val serifPack = MioOriginalPack.copy(
            id = "test_contentui_table_prose_pack",
            label = "Table Prose Serif",
            tokens = MioOriginalPack.tokens.copy(
                typography = MioOriginalPack.tokens.typography.copy(
                    fontFamily = FontFamily.Serif,
                    useExpressiveTypography = false,
                ),
            ),
        )
        val tableBlock = DocumentBlock.Table(
            blockId = "tbl1",
            alignments = listOf(TextAlignKind.START, TextAlignKind.START),
            rows = listOf(
                TableRowModel(
                    cells = listOf(
                        TableCellModel(listOf(InlineNode.Text("表头列")), isHeader = true),
                        TableCellModel(listOf(InlineNode.Text("说明列")), isHeader = true),
                    ),
                    isHeader = true,
                ),
                TableRowModel(
                    cells = listOf(
                        TableCellModel(listOf(InlineNode.Text("单元格正文样本"))),
                        TableCellModel(listOf(InlineNode.Text("单元格数值"))),
                    ),
                ),
            ),
        )
        val settledBlocks = listOf(
            StableMarkdownBlock(
                signature = "sp-h1",
                block = DocumentBlock.Heading("sp-h1", 1, listOf(InlineNode.Text("定稿标题"))),
                stableKey = "sp-h1",
            ),
            StableMarkdownBlock(
                signature = "sp-p1",
                block = DocumentBlock.Paragraph("sp-p1", listOf(InlineNode.Text("定稿散文跑道正文"))),
                stableKey = "sp-p1",
            ),
        )
        var capturedOps: List<ProseDrawOp> = emptyList()

        try {
            StylePackRegistry.register(serifPack)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(),
                    effectSettings = EffectSettings(styleKitId = serifPack.id),
                    fontSettings = FontSettings(fontSize = 24, fontWeight = 700),
                    isDark = false,
                ) {
                    CompositionLocalProvider(
                        LocalContentViewport provides null,
                        LocalProseOpsObserver provides { ops, _ -> capturedOps = ops },
                    ) {
                        Column(Modifier.width(360.dp)) {
                            MarkdownTable(table = tableBlock)
                            Box(Modifier.width(320.dp)) {
                                SettledProseRunContent(
                                    blocks = settledBlocks,
                                    blockGap = 12.dp,
                                    htmlEnabled = false,
                                )
                            }
                        }
                    }
                }
            }
            compose.waitForIdle()

            // MarkdownTable cell consumes fontSize, fontWeight, and pack fontFamily
            val tableCellLayout = layoutResultOf(compose.onNodeWithText("单元格正文样本").fetchSemanticsNode())
            assertEquals(24.sp, tableCellLayout.layoutInput.style.fontSize)
            assertEquals(FontWeight(700), tableCellLayout.layoutInput.style.fontWeight)
            assertEquals(FontFamily.Serif, tableCellLayout.layoutInput.style.fontFamily)

            // SettledProseRunContent consumes fontSize, fontWeight, and pack fontFamily on prose + scales heading
            val textOps = capturedOps.filterIsInstance<ProseDrawOp.Text>()
            val bodyOp = textOps.firstOrNull { it.layout.layoutInput.text.text.contains("定稿散文跑道正文") }
            val headingOp = textOps.firstOrNull { it.layout.layoutInput.text.text.contains("定稿标题") }
            assertTrue("Expected SettledProseRunContent body op", bodyOp != null)
            assertTrue("Expected SettledProseRunContent heading op", headingOp != null)
            val resolvedBody = requireNotNull(bodyOp)
            val resolvedHeading = requireNotNull(headingOp)
            assertEquals(24.sp, resolvedBody.layout.layoutInput.style.fontSize)
            assertEquals(FontWeight(700), resolvedBody.layout.layoutInput.style.fontWeight)
            assertEquals(FontFamily.Serif, resolvedBody.layout.layoutInput.style.fontFamily)
            assertTrue(
                "SettledProseRun heading must scale larger than 24.sp body (actual=${resolvedHeading.layout.layoutInput.style.fontSize})",
                resolvedHeading.layout.layoutInput.style.fontSize.value > 24f,
            )
            assertEquals(FontFamily.Serif, resolvedHeading.layout.layoutInput.style.fontFamily)
        } finally {
            StylePackRegistry.unregister(serifPack.id)
        }
    }

    @Test
    fun t08_markdownCodeBlockAndInlineCodeSpanConsumeCustomCodeFontFamily() {
        val customCodePack = MioOriginalPack.copy(
            id = "test_contentui_custom_code_font_pack",
            label = "Custom Code Font Pack",
            tokens = MioOriginalPack.tokens.copy(
                typography = StyleTypographyTokens(
                    fontFamily = FontFamily.Serif,
                    codeFontFamily = FontFamily.Cursive,
                    useExpressiveTypography = false,
                ),
            ),
        )
        val inlineCodeParagraph = DocumentBlock.Paragraph(
            blockId = "p_inline_code",
            inlines = listOf(
                InlineNode.Text("前文 "),
                InlineNode.CodeSpan("mioCodeToken"),
                InlineNode.Text(" 后文"),
            ),
        )
        var capturedMioCodeFont: FontFamily? = null

        try {
            StylePackRegistry.register(customCodePack)
            compose.setContent {
                ProvideMioStyleHost(
                    themeSettings = ThemeSettings(),
                    effectSettings = EffectSettings(styleKitId = customCodePack.id),
                    fontSettings = FontSettings(fontSize = 16, fontWeight = 400),
                    isDark = false,
                ) {
                    capturedMioCodeFont = MaterialTheme.mioCodeFontFamily
                    CompositionLocalProvider(LocalContentViewport provides null) {
                        Column(Modifier.width(360.dp)) {
                            MarkdownCodeBlock(
                                code = "val mioCodeBlock = 42",
                                language = "kotlin",
                            )
                            MarkdownDocumentBlock(block = inlineCodeParagraph, hazeState = null)
                        }
                    }
                }
            }
            compose.waitForIdle()

            assertEquals(FontFamily.Cursive, capturedMioCodeFont)

            val codeBlockLayout = layoutResultOf(compose.onNodeWithText("val mioCodeBlock = 42").fetchSemanticsNode())
            assertEquals(FontFamily.Cursive, codeBlockLayout.layoutInput.style.fontFamily)

            val inlineNode = compose.onNodeWithText("mioCodeToken", substring = true).fetchSemanticsNode()
            val annotated = inlineNode.config[SemanticsProperties.Text].first()
            val start = annotated.text.indexOf("mioCodeToken")
            val end = start + "mioCodeToken".length
            val codeSpanFamily = annotated.spanStyles
                .lastOrNull { it.start <= start && it.end >= end && it.item.fontFamily != null }
                ?.item?.fontFamily
            assertEquals(FontFamily.Cursive, codeSpanFamily)
        } finally {
            StylePackRegistry.unregister(customCodePack.id)
        }
    }

    @Test
    fun t08_inlineCacheKeyUsesStructuralBodyFontsEqualityAndStrongWeightStaysBolderAtHighBaseWeight() {
        val fontsA = CustomTextFonts.forStylePack(FontFamily.Serif, fontSizeSp = 18, fontWeight = 600)
        val fontsB = CustomTextFonts.forStylePack(FontFamily.Serif, fontSizeSp = 18, fontWeight = 600)
        assertTrue("Distinct CustomTextFonts instances should test structural equality", fontsA !== fontsB)

        val baseStyle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight(600))
        val keyA = InlineCacheKey(
            contentSignature = "sig",
            htmlEnabled = false,
            textStyle = baseStyle,
            contentColor = Color.Black,
            linkColor = Color.Blue,
            inlineCodeColor = Color.DarkGray,
            inlineCodeBackground = Color.LightGray,
            markBackground = Color.Yellow,
            markForeground = Color.Black,
            backgroundLuminance = 1f,
            mathCacheKey = null,
            bodyFonts = fontsA,
        )
        val keyB = InlineCacheKey(
            contentSignature = "sig",
            htmlEnabled = false,
            textStyle = baseStyle,
            contentColor = Color.Black,
            linkColor = Color.Blue,
            inlineCodeColor = Color.DarkGray,
            inlineCodeBackground = Color.LightGray,
            markBackground = Color.Yellow,
            markForeground = Color.Black,
            backgroundLuminance = 1f,
            mathCacheKey = null,
            bodyFonts = fontsB,
        )
        assertEquals(keyA, keyB)
        assertEquals(keyA.hashCode(), keyB.hashCode())

        val scheme = PresetThemes.first().getColorScheme(dark = false)
        val strongNodes = listOf(InlineNode.Strong(listOf(InlineNode.Text("加粗文本"))))
        val defaultStrong = buildRenderedParagraph(
            nodes = strongNodes,
            colorScheme = scheme,
            textStyle = TextStyle(fontWeight = FontWeight(400)),
            htmlEnabled = false,
            backgroundLuminance = 1f,
            latexMeasurer = null,
            contentColor = Color.Black,
        )
        assertEquals(FontWeight(600), defaultStrong.text.spanStyles.single().item.fontWeight)

        val heavyBaseStrong = buildRenderedParagraph(
            nodes = strongNodes,
            colorScheme = scheme,
            textStyle = TextStyle(fontWeight = FontWeight(700)),
            htmlEnabled = false,
            backgroundLuminance = 1f,
            latexMeasurer = null,
            contentColor = Color.Black,
        )
        assertEquals(FontWeight(900), heavyBaseStrong.text.spanStyles.single().item.fontWeight)
    }

    private fun layoutResultOf(node: androidx.compose.ui.semantics.SemanticsNode): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        val ok = node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true
        assertTrue("GetTextLayoutResult failed on node ${node.id}", ok && results.isNotEmpty())
        return results.first()
    }
}

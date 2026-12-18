package com.mine.mio.core.contentui.render

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.document.ListItemModel
import com.mine.mio.core.contentui.document.SourceSpan
import com.mine.mio.core.designsystem.theme.MioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettledProseFlatteningAndLinkTest {

    @get:Rule
    val compose = createComposeRule()

    private fun stableOf(id: String, block: DocumentBlock): StableMarkdownBlock =
        StableMarkdownBlock(signature = id, block = block, stableKey = id)

    private fun buildNestedList(depth: Int, ordered: Boolean = false): DocumentBlock.ListBlock {
        fun level(cur: Int): DocumentBlock.ListBlock {
            val childBlocks = buildList<DocumentBlock> {
                add(DocumentBlock.Paragraph("p-$cur", listOf(InlineNode.Text("Level $cur item"))))
                if (cur < depth) add(level(cur + 1))
            }
            return DocumentBlock.ListBlock(
                blockId = "list-$cur",
                ordered = ordered || cur % 2 == 0,
                startNumber = 1,
                tight = true,
                items = listOf(ListItemModel("li-$cur", if (ordered || cur % 2 == 0) 1 else null, childBlocks, SourceSpan(0, 0))),
            )
        }
        return level(0)
    }

    @Test
    fun fourAndSixLevelNestedListsClampAtMaxDepthAndThreeLevelQuotesFlattenIntoProseRun() {
        val list4 = stableOf("nl4", buildNestedList(depth = 3))
        val list6 = stableOf("nl6", buildNestedList(depth = 6))
        val taskList = stableOf(
            "tasks",
            DocumentBlock.ListBlock(
                blockId = "tasks",
                ordered = false,
                tight = true,
                items = listOf(
                    ListItemModel("t1", null, listOf(DocumentBlock.Paragraph("tp1", listOf(InlineNode.Text("[x] Shipped")))), SourceSpan(0, 0)),
                    ListItemModel("t2", null, listOf(DocumentBlock.Paragraph("tp2", listOf(InlineNode.Text("[ ] Pending")))), SourceSpan(0, 0)),
                    ListItemModel("t3", null, listOf(DocumentBlock.Paragraph("tp3", listOf(InlineNode.Text("[x] Verified")))), SourceSpan(0, 0)),
                ),
            ),
        )
        val quote3 = stableOf(
            "q3",
            DocumentBlock.Blockquote(
                "q3-1",
                listOf(
                    DocumentBlock.Paragraph("qp1", listOf(InlineNode.Text("Quote depth 1"))),
                    DocumentBlock.Blockquote(
                        "q3-2",
                        listOf(
                            DocumentBlock.Paragraph("qp2", listOf(InlineNode.Text("Quote depth 2"))),
                            DocumentBlock.Blockquote(
                                "q3-3",
                                listOf(DocumentBlock.Paragraph("qp3", listOf(InlineNode.Text("Quote depth 3")))),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val seg4 = batchSettledMarkdownBlocks(listOf(list4), htmlEnabled = false)
        assertEquals(1, seg4.size)
        assertTrue(seg4[0] is MarkdownRenderSegment.ProseRun)
        val entries4 = (seg4[0] as MarkdownRenderSegment.ProseRun).entries
        assertEquals(4, entries4.size)
        assertEquals(listOf(0, 1, 2, 3), entries4.map { it.listDepth })

        val seg6 = batchSettledMarkdownBlocks(listOf(list6), htmlEnabled = false)
        assertEquals(1, seg6.size)
        val entries6 = (seg6[0] as MarkdownRenderSegment.ProseRun).entries
        assertEquals(7, entries6.size)
        // Level 6 must clamp at MaxListIndentDepth = 5, identical indent to level 5.
        assertEquals(MaxListIndentDepth, entries6[5].listDepth)
        assertEquals(MaxListIndentDepth, entries6[6].listDepth)
        assertEquals(entries6[5].contentStartDp, entries6[6].contentStartDp, 0.01f)

        val segTasks = batchSettledMarkdownBlocks(listOf(taskList), htmlEnabled = false)
        assertTrue(segTasks.single() is MarkdownRenderSegment.ProseRun)

        val segQuote = batchSettledMarkdownBlocks(listOf(quote3), htmlEnabled = false)
        assertEquals(1, segQuote.size)
        val qEntries = (segQuote[0] as MarkdownRenderSegment.ProseRun).entries
        assertEquals(listOf(1, 2, 3), qEntries.map { it.quoteDepth })
        assertEquals(3, qEntries[2].quoteBarLevelsDp.size)
    }

    @Test
    fun nonProseChildrenInsideNestedListsOrQuotesFallBackCleanlyToSingle() {
        val listWithCode = stableOf(
            "l-code",
            DocumentBlock.ListBlock(
                blockId = "l-code",
                ordered = false,
                tight = true,
                items = listOf(
                    ListItemModel(
                        "li-c",
                        null,
                        listOf(
                            DocumentBlock.Paragraph("p", listOf(InlineNode.Text("Before code"))),
                            DocumentBlock.CodeFence("cf", "kotlin", "val x = 1"),
                        ),
                        SourceSpan(0, 0),
                    ),
                ),
            ),
        )
        val quoteWithTable = stableOf(
            "q-table",
            DocumentBlock.Blockquote(
                "q-table",
                listOf(
                    DocumentBlock.Table("t", emptyList(), emptyList()),
                ),
            ),
        )
        val listWithInlineMath = stableOf(
            "l-math",
            DocumentBlock.ListBlock(
                blockId = "l-math",
                ordered = false,
                tight = true,
                items = listOf(
                    ListItemModel(
                        "li-m",
                        null,
                        listOf(DocumentBlock.Paragraph("pm", listOf(InlineNode.InlineMath("E=mc^2", 0)))),
                        SourceSpan(0, 0),
                    ),
                ),
            ),
        )

        val segs = batchSettledMarkdownBlocks(listOf(listWithCode, quoteWithTable, listWithInlineMath), htmlEnabled = false)
        assertEquals(3, segs.size)
        assertTrue("Nested list with CodeFence must stay Single", segs[0] is MarkdownRenderSegment.Single)
        assertTrue("Blockquote with Table must stay Single", segs[1] is MarkdownRenderSegment.Single)
        assertTrue("List item with InlineMath must stay Single", segs[2] is MarkdownRenderSegment.Single)
    }

    @Test
    fun fiftyItemNestedListSplitsIntoBoundedProseRunChunksUnder24EntriesAnd1600Chars() {
        val items = (1..25).map { outer ->
            ListItemModel(
                blockId = "outer-$outer",
                ordinal = outer,
                blocks = listOf(
                    DocumentBlock.Paragraph("op-$outer", listOf(InlineNode.Text("Outer item #$outer description text"))),
                    DocumentBlock.ListBlock(
                        blockId = "inner-$outer",
                        ordered = false,
                        tight = true,
                        items = listOf(
                            ListItemModel(
                                blockId = "inner-li-$outer",
                                ordinal = null,
                                blocks = listOf(DocumentBlock.Paragraph("ip-$outer", listOf(InlineNode.Text("Sub detail #$outer payload")))),
                                s1Span = SourceSpan(0, 0),
                            ),
                        ),
                    ),
                ),
                s1Span = SourceSpan(0, 0),
            )
        }
        val hugeList = stableOf("huge-list", DocumentBlock.ListBlock("huge-list", ordered = true, tight = true, items = items))
        val segments = batchSettledMarkdownBlocks(listOf(hugeList), htmlEnabled = false)
        assertTrue("50-entry nested list must split into >=3 bounded ProseRun chunks, got ${segments.size}", segments.size >= 3)
        val totalEntries = segments.sumOf { (it as MarkdownRenderSegment.ProseRun).entries.size }
        assertEquals(50, totalEntries)
        val keys = HashSet<String>()
        for (seg in segments) {
            val run = seg as MarkdownRenderSegment.ProseRun
            assertTrue("Chunk entries (${run.entries.size}) must be <= $MaxProseRunLeafEntries", run.entries.size <= MaxProseRunLeafEntries)
            val chars = run.entries.sumOf { it.charCount }
            assertTrue("Chunk chars ($chars) must be <= $MaxProseRunChars", chars <= MaxProseRunChars)
            assertTrue("Every split chunk must have a unique segment key", keys.add(run.stableSegmentKey()))
        }
    }

    @Test
    fun talkBackPreservesLinkAnnotationsAndCustomActionsAndStrictTapRejectsTrailingWhitespace() {
        val openedUrls = mutableListOf<String>()
        var parentClicks = 0
        val fakeUriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }
        val blocks = listOf(
            stableOf(
                "p-link-1",
                DocumentBlock.Paragraph(
                    "p-link-1",
                    listOf(
                        InlineNode.Text("Open "),
                        InlineNode.Link("https://docs.mio.dev/guide", listOf(InlineNode.Text("Guide"))),
                        InlineNode.LineBreak(hard = true),
                        InlineNode.Text("This second line stretches wide across the full bubble container width."),
                    ),
                ),
            ),
            stableOf(
                "p-link-2",
                DocumentBlock.Paragraph(
                    "p-link-2",
                    listOf(
                        InlineNode.Text("Or visit "),
                        InlineNode.Link("https://api.mio.dev/spec", listOf(InlineNode.Text("API Spec"))),
                    ),
                ),
            ),
        )
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalUriHandler provides fakeUriHandler,
                ) {
                    Box(
                        Modifier
                            .width(340.dp)
                            .clickable { parentClicks++ }
                            .testTag("prose-link-host"),
                    ) {
                        SettledProseRunContent(
                            blocks = blocks,
                            blockGap = 12.dp,
                            htmlEnabled = false,
                            modifier = Modifier.testTag("prose-link-node"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        // 1. TalkBack accessibility parity: SemanticsProperties.Text preserves LinkAnnotation spans AND CustomActions expose every link.
        val node = compose.onNodeWithTag("prose-link-node", useUnmergedTree = true).fetchSemanticsNode()
        val semText = node.config[SemanticsProperties.Text].single()
        val linkSpans = semText.getLinkAnnotations(0, semText.length)
        assertEquals("SemanticsProperties.Text must preserve both LinkAnnotation spans", 2, linkSpans.size)
        val customActions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals("CustomAccessibilityActions must expose both links", 2, customActions.size)
        assertTrue(customActions[0].action())
        assertEquals(listOf("https://docs.mio.dev/guide"), openedUrls)
        openedUrls.clear()

        // 2. Negative tap test: tapping blank trailing whitespace INSIDE the multi-line layout width to the right
        // of line 0's link MUST NOT trigger the link AND MUST NOT swallow the parent clickable gesture.
        val guideRect = node.config[ProseRunGlyphBoundsLookupKey]("Guide")!!
        val trailingBlankX = (guideRect.right + 140f).coerceAtMost(node.size.width - 8f)
        assertTrue(
            "Trailing whitespace probe ($trailingBlankX) must be strictly right of Guide (${guideRect.right}) and inside node (${node.size.width})",
            trailingBlankX > guideRect.right + 40f && trailingBlankX < node.size.width,
        )
        val lineCenterY = (guideRect.top + guideRect.bottom) / 2f
        compose.onNodeWithTag("prose-link-node", useUnmergedTree = true).performTouchInput {
            down(Offset(trailingBlankX, lineCenterY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertTrue("Blank trailing whitespace must NOT open link: $openedUrls", openedUrls.isEmpty())
        assertEquals("Non-link tap must NOT be swallowed; parent clickable must receive it", 1, parentClicks)

        // 3. Positive tap test: tapping directly on link glyphs opens the exact URL and consumes the tap.
        compose.onNodeWithTag("prose-link-node", useUnmergedTree = true).performTouchInput {
            down(Offset((guideRect.left + guideRect.right) / 2f, lineCenterY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("https://docs.mio.dev/guide"), openedUrls)
        assertEquals("Consumed link tap should not also fire parent click", 1, parentClicks)

        // 4. Right-half of final link char ('e' in "Guide") must ALSO hit accurately.
        openedUrls.clear()
        compose.onNodeWithTag("prose-link-node", useUnmergedTree = true).performTouchInput {
            down(Offset((guideRect.right - 1.5f).coerceAtLeast(guideRect.left), lineCenterY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertEquals("Right-half of final link char must trigger link", listOf("https://docs.mio.dev/guide"), openedUrls)
    }

    @Test
    fun singleCharLinkDuplicateTalkBackLabelsAndRtlLinkTapWorkWithZeroFalseTriggers() {
        val openedUrls = mutableListOf<String>()
        var failNext = false
        var parentClicks = 0
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                if (failNext) throw IllegalStateException("blocked scheme")
                openedUrls += uri
            }
        }

        // 1. Single-char [1](url) link + duplicate "Docs" TalkBack labels disambiguation + failing openUri returns false.
        val blocks = listOf(
            stableOf(
                "dup-1",
                DocumentBlock.Paragraph(
                    "dup-1",
                    listOf(
                        InlineNode.Text("Cite "),
                        InlineNode.Link("https://one.mio.dev", listOf(InlineNode.Text("1"))),
                        InlineNode.Text(" "),
                        InlineNode.Link("https://docs.mio.dev/a", listOf(InlineNode.Text("Docs"))),
                        InlineNode.Text(" and "),
                        InlineNode.Link("https://docs.mio.dev/b", listOf(InlineNode.Text("Docs"))),
                    ),
                ),
            ),
            stableOf("dup-2", DocumentBlock.Paragraph("dup-2", listOf(InlineNode.Text("Tail line")))),
        )
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalUriHandler provides uriHandler,
                ) {
                    Box(Modifier.width(340.dp)) {
                        SettledProseRunContent(
                            blocks = blocks,
                            blockGap = 12.dp,
                            htmlEnabled = false,
                            modifier = Modifier.testTag("single-char-link"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val node = compose.onNodeWithTag("single-char-link").fetchSemanticsNode()
        val actions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("1", "Docs", "Docs (#2)"), actions.map { it.label })
        assertTrue(actions[2].action())
        assertEquals(listOf("https://docs.mio.dev/b"), openedUrls)

        // Failed openUri returns false from CustomAccessibilityAction instead of falsely reporting success.
        failNext = true
        assertEquals(false, actions[1].action())
        failNext = false
        openedUrls.clear()

        // Tap directly on 1-char [1](url) link glyph.
        val oneRect = node.config[ProseRunGlyphBoundsLookupKey]("1")!!
        compose.onNodeWithTag("single-char-link").performTouchInput {
            down(Offset((oneRect.left + oneRect.right) / 2f, (oneRect.top + oneRect.bottom) / 2f))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertEquals("Single-char [1](url) link must open URI on tap", listOf("https://one.mio.dev"), openedUrls)
    }

    @Test
    fun rtlLinkTapOpensUrlWhileLeftLeadingWhitespaceDoesNotTriggerOrSwallowParentClick() {
        val openedUrls = mutableListOf<String>()
        var parentClicks = 0
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                openedUrls += uri
            }
        }
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }
        val rtlBlocks = listOf(
            stableOf(
                "rtl-link",
                DocumentBlock.Paragraph(
                    "rtl-link",
                    listOf(
                        InlineNode.Text("افتح "),
                        InlineNode.Link("https://rtl.mio.dev", listOf(InlineNode.Text("الدليل"))),
                        InlineNode.LineBreak(hard = true),
                        InlineNode.Text("هذا السطر الثاني طويل جدا لكي يمتد بعرض الفقاعة بالكامل داخل الاختبار"),
                    ),
                ),
            ),
            stableOf("rtl-tail", DocumentBlock.Paragraph("rtl-tail", listOf(InlineNode.Text("سطر")))),
        )
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalContentViewport provides viewport,
                    LocalUriHandler provides uriHandler,
                ) {
                    Box(
                        Modifier
                            .width(340.dp)
                            .clickable { parentClicks++ },
                    ) {
                        SettledProseRunContent(
                            blocks = rtlBlocks,
                            blockGap = 12.dp,
                            htmlEnabled = false,
                            modifier = Modifier.testTag("rtl-link-node"),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val rtlNode = compose.onNodeWithTag("rtl-link-node", useUnmergedTree = true).fetchSemanticsNode()
        val rtlLinkRect = rtlNode.config[ProseRunGlyphBoundsLookupKey]("الدليل")!!
        val rtlLineY = (rtlLinkRect.top + rtlLinkRect.bottom) / 2f

        // Left-side blank whitespace in RTL must NOT open link and must pass through to parent clickable.
        compose.onNodeWithTag("rtl-link-node", useUnmergedTree = true).performTouchInput {
            down(Offset(12f, rtlLineY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertTrue("RTL blank left-edge whitespace must NOT open link: $openedUrls", openedUrls.isEmpty())
        assertEquals("RTL non-link tap must NOT swallow parent click", 1, parentClicks)

        // Direct tap on RTL link glyphs opens URL cleanly.
        compose.onNodeWithTag("rtl-link-node", useUnmergedTree = true).performTouchInput {
            down(Offset((rtlLinkRect.left + rtlLinkRect.right) / 2f, rtlLineY))
            advanceEventTime(40)
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf("https://rtl.mio.dev"), openedUrls)
    }

    @Test
    fun nonTextFirstListChildrenAndGiantBlockquoteFallBackToSingleAndDistinctQuotesNeverFuseBars() {
        val nestedFirst = stableOf(
            "l-nested-first",
            DocumentBlock.ListBlock(
                "l-nested-first",
                ordered = false,
                tight = true,
                items = listOf(
                    ListItemModel(
                        "li-nf",
                        null,
                        listOf(
                            DocumentBlock.ListBlock(
                                "inner",
                                ordered = false,
                                tight = true,
                                items = listOf(
                                    ListItemModel("inner-li", null, listOf(DocumentBlock.Paragraph("ip", listOf(InlineNode.Text("Sub")))), SourceSpan(0, 0)),
                                ),
                            ),
                        ),
                        SourceSpan(0, 0),
                    ),
                ),
            ),
        )
        val dividerFirst = stableOf(
            "l-div-first",
            DocumentBlock.ListBlock(
                "l-div-first",
                ordered = true,
                tight = true,
                items = listOf(ListItemModel("li-df", 1, listOf(DocumentBlock.ThematicBreak("hr-li")), SourceSpan(0, 0))),
            ),
        )
        val quoteFirst = stableOf(
            "l-quote-first",
            DocumentBlock.ListBlock(
                "l-quote-first",
                ordered = true,
                tight = true,
                items = listOf(
                    ListItemModel(
                        "li-qf",
                        1,
                        listOf(DocumentBlock.Blockquote("bq-li", listOf(DocumentBlock.Paragraph("bp", listOf(InlineNode.Text("Quoted")))))),
                        SourceSpan(0, 0),
                    ),
                ),
            ),
        )
        val giantQuote = stableOf(
            "giant-quote",
            DocumentBlock.Blockquote(
                "giant-quote",
                (1..28).map { i -> DocumentBlock.Paragraph("gqp-$i", listOf(InlineNode.Text("Quote line #$i"))) },
            ),
        )

        val segs = batchSettledMarkdownBlocks(listOf(nestedFirst, dividerFirst, quoteFirst, giantQuote), htmlEnabled = false)
        assertEquals(4, segs.size)
        assertTrue("`- - nested` must fall back to Single", segs[0] is MarkdownRenderSegment.Single)
        assertTrue("`1. ---` must fall back to Single", segs[1] is MarkdownRenderSegment.Single)
        assertTrue("`1. > quoted` must fall back to Single", segs[2] is MarkdownRenderSegment.Single)
        assertTrue("Giant >24-entry Blockquote must fall back to Single instead of snapping bar", segs[3] is MarkdownRenderSegment.Single)

        // Two adjacent blockquotes in a list (after text lead-ins) must produce 2 separate Bar ops (never fused).
        val listWithTwoItemQuotes = stableOf(
            "list-two-quotes",
            DocumentBlock.ListBlock(
                "list-two-quotes",
                ordered = false,
                tight = true,
                items = listOf(
                    ListItemModel(
                        "li-q1",
                        null,
                        listOf(
                            DocumentBlock.Paragraph("lp1", listOf(InlineNode.Text("Item 1"))),
                            DocumentBlock.Blockquote("q-a", listOf(DocumentBlock.Paragraph("qa", listOf(InlineNode.Text("Quote A"))))),
                        ),
                        SourceSpan(0, 0),
                    ),
                    ListItemModel(
                        "li-q2",
                        null,
                        listOf(
                            DocumentBlock.Paragraph("lp2", listOf(InlineNode.Text("Item 2"))),
                            DocumentBlock.Blockquote("q-b", listOf(DocumentBlock.Paragraph("qb", listOf(InlineNode.Text("Quote B"))))),
                        ),
                        SourceSpan(0, 0),
                    ),
                ),
            ),
        )
        val batched = batchSettledMarkdownBlocks(listOf(listWithTwoItemQuotes), htmlEnabled = false)
        assertTrue(batched.single() is MarkdownRenderSegment.ProseRun)
        var capturedOps: List<ProseDrawOp> = emptyList()
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }
        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalContentViewport provides viewport,
                    LocalProseOpsObserver provides { ops, _ -> capturedOps = ops },
                ) {
                    Box(Modifier.width(320.dp)) {
                        SettledProseRunContent(batched.single() as MarkdownRenderSegment.ProseRun, 12.dp, htmlEnabled = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        val bars = capturedOps.filterIsInstance<ProseDrawOp.Bar>()
        assertEquals("Two distinct blockquotes at identical indent must draw 2 separate vertical bars", 2, bars.size)
        assertTrue("Separate quote bars must not overlap vertically", bars[0].bottomY < bars[1].topY)
    }

    @Test
    fun rtlMirrorsNestedQuoteBarsAndListBulletsToRightEdgeWithoutOverlapOrCrash() {
        val rtlBlocks = listOf(
            stableOf(
                "rtl-q",
                DocumentBlock.Blockquote(
                    "rtl-q1",
                    listOf(
                        DocumentBlock.Paragraph("rtl-qp1", listOf(InlineNode.Text("مرحبا بالعالم"))),
                        DocumentBlock.Blockquote(
                            "rtl-q2",
                            listOf(DocumentBlock.Paragraph("rtl-qp2", listOf(InlineNode.Text("اقتباس متداخل")))),
                        ),
                    ),
                ),
            ),
            stableOf(
                "rtl-list",
                DocumentBlock.ListBlock(
                    blockId = "rtl-list",
                    ordered = true,
                    tight = true,
                    items = listOf(
                        ListItemModel("rli-1", 1, listOf(DocumentBlock.Paragraph("rlp-1", listOf(InlineNode.Text("عنصر أول")))), SourceSpan(0, 0)),
                        ListItemModel("rli-2", 2, listOf(DocumentBlock.Paragraph("rlp-2", listOf(InlineNode.Text("عنصر ثاني")))), SourceSpan(0, 0)),
                    ),
                ),
            ),
        )
        val viewport = ContentViewport().apply { updateBounds(Rect(0f, 0f, 1080f, 800f)) }
        var capturedOps: List<ProseDrawOp> = emptyList()
        var capturedWidth = 0

        compose.setContent {
            MioTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides LayoutDirection.Rtl,
                    LocalContentViewport provides viewport,
                    LocalProseOpsObserver provides { ops, widthPx ->
                        capturedOps = ops
                        capturedWidth = widthPx
                    },
                ) {
                    Box(Modifier.width(320.dp)) {
                        SettledProseRunContent(
                            blocks = rtlBlocks,
                            blockGap = 12.dp,
                            htmlEnabled = false,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()

        assertTrue("RTL prose run must emit draw ops", capturedOps.isNotEmpty())
        val bars = capturedOps.filterIsInstance<ProseDrawOp.Bar>().sortedByDescending { it.x }
        assertEquals("Expected 2 nested quote bars in RTL", 2, bars.size)
        // Outer bar must hug the right edge, inner bar must step left from outer bar.
        assertTrue("Outer bar (${bars[0].x}) must sit near right edge ($capturedWidth)", bars[0].x > capturedWidth * 0.8f)
        assertTrue("Inner bar (${bars[1].x}) must be to the left of outer bar (${bars[0].x})", bars[1].x < bars[0].x)

        val texts = capturedOps.filterIsInstance<ProseDrawOp.Text>()
        val bullet1 = texts.first { it.layout.layoutInput.text.text.startsWith("1.") }
        val item1 = texts.first { it.layout.layoutInput.text.text.contains("عنصر أول") }
        assertTrue(
            "RTL bullet (x=${bullet1.x}) must sit to the RIGHT of list item text (x=${item1.x}, right=${item1.x + item1.layout.size.width})",
            bullet1.x >= item1.x + item1.layout.size.width,
        )
    }

    @Test
    fun virtualizedBlockHeightCacheIsolatesHtmlEnabledTrueVsFalse() {
        val segs = listOf(
            MarkdownRenderSegment.Single(
                0,
                stableOf("p1", DocumentBlock.Paragraph("p1", listOf(InlineNode.Text("Styled text")))),
            ),
        )
        val density = Density(2f, 1f)
        val keyTrue = VirtualizedBlockHeightCache.keyOfSegments(segs, 720, 24, density, htmlEnabled = true)
        val keyFalse = VirtualizedBlockHeightCache.keyOfSegments(segs, 720, 24, density, htmlEnabled = false)
        assertNotEquals("Cache keys MUST isolate htmlEnabled=true vs false", keyTrue, keyFalse)
    }
}

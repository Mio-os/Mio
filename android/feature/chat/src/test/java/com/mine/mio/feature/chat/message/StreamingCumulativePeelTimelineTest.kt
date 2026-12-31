package com.mine.mio.feature.chat.message

import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 单条助手消息多步流式累计剥离与严格 0px 缩高不变量专项回归测试
 * （拆离自 SingleMessageBubbleTimelineTest 以严守 lineGate 800 行硬门）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class StreamingCumulativePeelTimelineTest {
    private val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
    private val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
    private val userMsg = ChatMessage("u-cum", ChatRole.User, listOf(ChatMessagePart.Text("逐步排查全部模块")))

    private fun stepText(step: Int, paras: Int): String =
        (1..paras).joinToString("\n\n") { p -> "第 $step 步第 $p 段中等正文说明，单步不过阈值但多步累计会撑高整个单气泡。" }

    private fun resolveFrame(
        id: String,
        cache: ChatTimelineRowsCache,
        parts: List<ChatMessagePart>,
        generating: Boolean = true,
        provideArtifacts: Boolean = true,
        artifactOverrides: Map<Int, MarkdownArtifact> = emptyMap(),
    ): List<ChatTimelineRow.AssistantBubble> {
        val msg = ChatMessage(id, ChatRole.Assistant, parts)
        val artifacts = if (!provideArtifacts) {
            emptyMap()
        } else {
            parts.mapIndexedNotNull { idx, part ->
                val text = (part as? ChatMessagePart.Text)?.content ?: return@mapIndexedNotNull null
                val art = artifactOverrides[idx] ?: parseToArtifactCached(text, latex = false, cacheResult = false)
                idx to art
            }.toMap()
        }
        val msgs = listOf(userMsg, msg)
        val prep = mapOf(id to PreparedMessage(msg, msg.parts, artifacts, 0, inputs))
        val turns = computeTurnPresentations(msgs, preparedMessages = prep, generating = generating, config = config)
        return cache.resolve(
            msgs,
            turns,
            prep,
            generating = generating,
            newerCount = 0,
            hasUserMessage = true,
            config = config,
            readOnly = false,
        ).filterIsInstance<ChatTimelineRow.AssistantBubble>()
    }

    @Test
    fun multiStepModerateStreamingProsePeelsCumulativelyWithoutShrinkingHead() {
        val cache = ChatTimelineRowsCache()
        val t1 = stepText(1, 3)
        val t2 = stepText(2, 3)
        val t3 = stepText(3, 2)
        val t4 = stepText(4, 3)
        val t5Long = stepText(5, 10)

        // Frame 1: 1 step (3 blocks) -> unpeeled WholeBatch
        val f1 = resolveFrame("a-cum", cache, listOf(ChatMessagePart.Text(t1)))
        assertEquals(1, f1.size)
        val baseKey = f1[0].stableKey
        val prePeelContentType = f1[0].contentType

        // Frame 2: 2 steps (6 blocks <= StreamingSliceMinBlocks) -> still unpeeled WholeBatch
        val f2 = resolveFrame(
            "a-cum",
            cache,
            listOf(
                ChatMessagePart.Text(t1),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "c1"),
                ChatMessagePart.Text(t2),
            ),
        )
        assertEquals(1, f2.size)
        assertEquals(baseKey, f2[0].stableKey)

        // Frame 3: 3 steps (3 + 3 + 2 = 8 blocks > 6) -> MUST peel cumulatively!
        val f3 = resolveFrame(
            "a-cum",
            cache,
            listOf(
                ChatMessagePart.Text(t1),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "c1"),
                ChatMessagePart.Text(t2),
                ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "c2"),
                ChatMessagePart.Text(t3),
            ),
        )
        assertEquals("Cumulative 8 blocks across 3 moderate steps must peel into 2 seamless rows", 2, f3.size)
        assertEquals(baseKey, f3[0].stableKey)
        assertEquals(prePeelContentType, f3[0].contentType)
        val headSlice = f3[0].slice as AssistantBubbleSlice.WholeBatch
        assertEquals("Pinned head row must retain prior 2 items to prevent scrollOffset truncation", 2, headSlice.items.size)
        assertFalse(f3[0].openTop)
        assertTrue(f3[0].openBottom)
        assertEquals(ChatRowGap.None, f3[0].gapAfter)
        assertTrue(f3[1].openTop)
        assertFalse(f3[1].openBottom)
        assertTrue(f3.none { shouldRevealAssistantBubbleRow(it) })

        // Frame 4: step 4 (moderate) + step 5 (10-block long) append below; step 5 sub-peels seamlessly!
        val f3Step3Key = f3[1].stableKey
        val f4Parts = listOf(
            ChatMessagePart.Text(t1),
            ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "c1"),
            ChatMessagePart.Text(t2),
            ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "c2"),
            ChatMessagePart.Text(t3),
            ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "c3"),
            ChatMessagePart.Text(t4),
            ChatMessagePart.Tool("run_tests", "ok", running = false, toolCallId = "c4"),
            ChatMessagePart.Text(t5Long),
        )
        val f4 = resolveFrame("a-cum", cache, f4Parts)
        assertTrue("Step 4 + long step 5 must keep head/step3 and sub-peel step 5, got ${f4.size}", f4.size >= 5)
        assertEquals(baseKey, f4[0].stableKey)
        assertEquals(f3Step3Key, f4[1].stableKey)
        assertTrue(f4.all { it.bubblePosition == BubbleGroupPosition.Solo })
        assertFalse(f4.first().openTop)
        assertFalse(f4.last().openBottom)
        for (i in 0 until f4.lastIndex) {
            assertTrue(f4[i].openBottom)
            assertTrue(f4[i + 1].openTop)
            assertEquals(ChatRowGap.None, f4[i].gapAfter)
        }

        // Frame 5: settle in-place (generating: true -> false) keeps identical keys & topology (zero collapse)
        val f5 = resolveFrame("a-cum", cache, f4Parts, generating = false)
        assertEquals(f4.map { it.stableKey }, f5.map { it.stableKey })
        assertEquals(f4.map { it.openTop to it.openBottom }, f5.map { it.openTop to it.openBottom })

        // Frame 6: growing existing tail item crosses cumulative threshold -> peels at tail block boundary (0px shrink)
        val growCache = ChatTimelineRowsCache()
        val g1 = resolveFrame(
            "a-cum-grow",
            growCache,
            listOf(
                ChatMessagePart.Text(stepText(1, 3)),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "g1"),
                ChatMessagePart.Text(stepText(2, 2)),
                ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "g2"),
                ChatMessagePart.Text(stepText(3, 1)),
            ),
        )
        assertEquals("6 cumulative blocks across 3 steps stay unpeeled WholeBatch", 1, g1.size)
        val g2 = resolveFrame(
            "a-cum-grow",
            growCache,
            listOf(
                ChatMessagePart.Text(stepText(1, 3)),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "g1"),
                ChatMessagePart.Text(stepText(2, 2)),
                ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "g2"),
                ChatMessagePart.Text(stepText(3, 3)),
            ),
        )
        assertTrue("Growing existing tail from 1 -> 3 blocks (cumulative 8 > 6) must peel at block boundary, got ${g2.size}", g2.size >= 2)
        assertEquals(g1[0].stableKey, g2[0].stableKey)
        val g2Head = g2[0].slice as AssistantBubbleSlice.MarkdownBlocks
        assertEquals(2, g2Head.leadingItems.size)
        assertEquals(1, g2Head.blocks.size)

        // Frame 7: cold reconnect mid-stream (fresh cache, 4 moderate steps already present -> immediately virtualizes)
        val reconnectCache = ChatTimelineRowsCache()
        val reconnectBubbles = resolveFrame(
            "a-cum-reconnect",
            reconnectCache,
            listOf(
                ChatMessagePart.Text(t1),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "r1"),
                ChatMessagePart.Text(t2),
                ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "r2"),
                ChatMessagePart.Text(t3),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "r3"),
                ChatMessagePart.Text(t4),
            ),
        )
        assertEquals("Mid-stream reconnect with 4 moderate steps (11 blocks) must immediately virtualize into 4 rows", 4, reconnectBubbles.size)
        assertTrue(reconnectBubbles.first().slice is AssistantBubbleSlice.WholeBatch)
    }

    @Test
    fun streamingPeelZeroShrinkGuardsHoldForCharGrowthReplyImageNullArtifactsAndHighHeadBlocks() {
        // 1) P1-1A: 既有尾块不增块数仅续吐字符跨过 2400 字时严禁向下截短 baseKey 头块（0px 缩高）
        val charCache = ChatTimelineRowsCache()
        val p1100 = "甲".repeat(360) + "\n\n" + "乙".repeat(360) + "\n\n" + "丙".repeat(360)
        val p1250 = "甲".repeat(360) + "\n\n" + "乙".repeat(360) + "\n\n" + "丙".repeat(600)
        assertEquals(
            1,
            resolveFrame(
                "a-no-shrink-chars",
                charCache,
                listOf(ChatMessagePart.Text(p1100), ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "ns1"), ChatMessagePart.Text(p1100)),
            ).size,
        )
        assertEquals(
            "Same block count crossing 2400 chars MUST NOT shrink baseKey from 3 blocks down to 2",
            1,
            resolveFrame(
                "a-no-shrink-chars",
                charCache,
                listOf(ChatMessagePart.Text(p1100), ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "ns1"), ChatMessagePart.Text(p1250)),
            ).size,
        )

        // 2) P1-1B: 未剥离 WholeBatch 上新追加 replyImage 跨过累计阈值时，钉住既有 2 项并仅把 replyImage 剥到 tail:ri
        val riNewCache = ChatTimelineRowsCache()
        val ri1 = resolveFrame(
            "a-ri-new",
            riNewCache,
            listOf(ChatMessagePart.Text(stepText(1, 3)), ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "ri1"), ChatMessagePart.Text(stepText(2, 2))),
        )
        assertEquals(1, ri1.size)
        val ri2 = resolveFrame(
            "a-ri-new",
            riNewCache,
            listOf(
                ChatMessagePart.Text(stepText(1, 3)),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "ri1"),
                ChatMessagePart.Text(stepText(2, 2)),
                ChatMessagePart.Image("file:///tmp/reply_image_cum.png"),
            ),
        )
        assertEquals("Adding replyImage across cumulative threshold must peel only tail:ri without shrinking head", 2, ri2.size)
        assertEquals(ri1[0].stableKey, ri2[0].stableKey)
        assertEquals(2, (ri2[0].slice as AssistantBubbleSlice.WholeBatch).items.size)
        assertTrue(ri2[1].stableKey.endsWith("#s:tail:ri"))

        // 3) P1-A: 上一帧 WholeBatch 已渲染 replyImage（headHasReplyImage=true），次帧追加新步骤跨阈时，
        //    原图必须留在 baseKey 首行内（0px 缩高、绝不扯出到 tail:ri）
        val riKeepCache = ChatTimelineRowsCache()
        val keep1 = resolveFrame(
            "a-ri-keep",
            riKeepCache,
            listOf(
                ChatMessagePart.Text(stepText(1, 3)),
                ChatMessagePart.Image("file:///tmp/reply_image_in_head.png"),
            ),
        )
        assertEquals(1, keep1.size)
        val keep2 = resolveFrame(
            "a-ri-keep",
            riKeepCache,
            listOf(
                ChatMessagePart.Text(stepText(1, 3)),
                ChatMessagePart.Image("file:///tmp/reply_image_in_head.png"),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "rk1"),
                ChatMessagePart.Text(stepText(2, 3)),
            ),
        )
        assertEquals("Prior replyImage in baseKey must stay in head row when next step peels", 2, keep2.size)
        assertEquals(keep1[0].stableKey, keep2[0].stableKey)
        val keep2Head = keep2[0].slice as AssistantBubbleSlice.WholeBatch
        assertEquals(1, keep2Head.items.size)
        assertEquals("file:///tmp/reply_image_in_head.png", keep2Head.replyImage?.url)
        assertTrue("Must NOT duplicate/yank head replyImage into tail:ri", keep2.none { it.stableKey.endsWith("#s:tail:ri") })

        // 4) P2-A: 7 块低冻结（frozen=3 < 4）未剥离后涨到 8 块跨阈时，必须锁定 headCount == 7 严禁截短成 6 缩高
        val highHeadCache = ChatTimelineRowsCache()
        val sevenText = stepText(1, 7)
        val eightText = stepText(1, 8)
        val parsed7 = parseToArtifactCached(sevenText, latex = false, cacheResult = false)
        val lowFrozen7 = MarkdownArtifact(parsed7.formulas, parsed7.blocks, sourceLength = sevenText.length, frozenBlockCount = 3)
        assertEquals(
            1,
            resolveFrame("a-high-head", highHeadCache, listOf(ChatMessagePart.Text(sevenText)), artifactOverrides = mapOf(0 to lowFrozen7)).size,
        )
        val peeled8 = resolveFrame("a-high-head", highHeadCache, listOf(ChatMessagePart.Text(eightText)))
        assertEquals(2, peeled8.size)
        assertEquals("Previously rendered 7 blocks MUST stay locked at headCount=7 instead of shrinking to 6", 7, (peeled8[0].slice as AssistantBubbleSlice.MarkdownBlocks).blocks.size)

        // 5) P1-2 (单步): 夹带 1 帧 tailArtifact == null 绝不把 headBlockCount=6 覆写成 0 致坍缩为 1
        val nullArtCache = ChatTimelineRowsCache()
        assertEquals(1, resolveFrame("a-null-art", nullArtCache, listOf(ChatMessagePart.Text(stepText(1, 6))), provideArtifacts = true).size)
        assertEquals(1, resolveFrame("a-null-art", nullArtCache, listOf(ChatMessagePart.Text(stepText(1, 6))), provideArtifacts = false).size)
        val afterNullArt = resolveFrame("a-null-art", nullArtCache, listOf(ChatMessagePart.Text(stepText(1, 8))), provideArtifacts = true)
        assertTrue(afterNullArt.size >= 2)
        assertEquals(6, (afterNullArt[0].slice as AssistantBubbleSlice.MarkdownBlocks).blocks.size)

        // 6) P2-B (多步): 2 步已编译（headItemCount=2）→ 第 3 步未编译回退帧 → 第 3 步编译完成跨阈时，
        //    必须保留 headItemCount=2 项级剥离，严禁被未编译中间帧过早抬升为 3
        val multiNullCache = ChatTimelineRowsCache()
        val twoSteps = listOf(
            ChatMessagePart.Text(stepText(1, 3)),
            ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "mn1"),
            ChatMessagePart.Text(stepText(2, 3)),
        )
        val threeSteps = twoSteps + listOf(
            ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "mn2"),
            ChatMessagePart.Text(stepText(3, 1)),
        )
        assertEquals(1, resolveFrame("a-multi-null", multiNullCache, twoSteps, provideArtifacts = true).size)
        assertEquals(1, resolveFrame("a-multi-null", multiNullCache, threeSteps, provideArtifacts = false).size)
        val multiAfterNull = resolveFrame("a-multi-null", multiNullCache, threeSteps, provideArtifacts = true)
        assertEquals("Unprepared intermediate frame must NOT ratchet headItemCount from 2 to 3", 2, multiAfterNull.size)
        assertEquals(2, (multiAfterNull[0].slice as AssistantBubbleSlice.WholeBatch).items.size)
    }
}

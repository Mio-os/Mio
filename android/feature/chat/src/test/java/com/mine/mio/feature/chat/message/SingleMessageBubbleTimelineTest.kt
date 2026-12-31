package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.parseToArtifactCached
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.MessageSource
import com.mine.mio.core.model.NativeSearchReport
import com.mine.mio.core.model.NativeWebSearch
import com.mine.mio.feature.chat.message.parts.MediaTaskCardKind
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 单条助手消息统一单气泡专项回归测试（拆离自 FlatChatTimelineArchitectureTest 以严守 lineGate 800 行硬门）：
 * 1. 同回合跨消息自动化续跑（GOAL）保留按消息分泡提醒（First/Last + FusedBubbleGap），每条消息内部多步合为单泡；
 * 2. 多步消息尾部超长流式剥离（先短后长、先长后短、先长再长 + replyImage、定稿原位升格、真实 Compose leadingItems 渲染）；
 * 3. 冷加载多步短正文历史消息按整批累计自动拍平为无缝单气泡切片；
 * 4. 全类非文本可见块与媒体任务卡按原序留在单气泡内，纯过程+工具回显图产出 0 气泡。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class SingleMessageBubbleTimelineTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun multiMessageContinuationKeepsSeparateBubblesWhileMergingIntraMessageSteps() {
        val messages = listOf(
            ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("两阶段任务"))),
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Text("续跑前第一段"),
                    ChatMessagePart.Tool("read_file", "ok", toolCallId = "t1"),
                    ChatMessagePart.Text("续跑前第二段"),
                ),
            ),
            ChatMessage(
                id = "ev_goal",
                role = ChatRole.User,
                parts = listOf(ChatMessagePart.Text("继续执行第二阶段")),
                source = MessageSource.GOAL,
            ),
            ChatMessage(
                id = "a2",
                role = ChatRole.Assistant,
                parts = listOf(
                    ChatMessagePart.Text("续跑后第一段"),
                    ChatMessagePart.Tool("run_tests", "ok", toolCallId = "t2"),
                    ChatMessagePart.Text("续跑后第二段"),
                ),
            ),
        )
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val turns = computeTurnPresentations(messages, generating = false, config = config)
        val rows = computeChatTimelineRows(messages, turns, generating = false, hasUserMessage = true, config = config)

        val bubbleRows = rows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals("Two continuation assistant messages must emit 2 bubbles (not 4)", 2, bubbleRows.size)
        assertEquals("a1", bubbleRows[0].messageId)
        assertEquals(BubbleGroupPosition.First, bubbleRows[0].bubblePosition)
        assertEquals(ChatRowGap.FusedBubbleGap, bubbleRows[0].gapAfter)
        assertEquals("a2", bubbleRows[1].messageId)
        assertEquals(BubbleGroupPosition.Last, bubbleRows[1].bubblePosition)
        assertEquals(ChatRowGap.ActionRowGap, bubbleRows[1].gapAfter)
    }

    @Test
    fun multiStepMessageWithLongStreamingTailPeelsSeamlesslyInSingleBubble() {
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val cache = ChatTimelineRowsCache()
        val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)
        val shortTail = (1..3).joinToString("\n\n") { "第 $it 段尾段短流式正文。" }
        val longTail = (1..10).joinToString("\n\n") { "第 $it 段尾部长篇流式正文内容，用于在多步工具调用后的最终输出阶段触发无缝前缀剥离。" }
        val userMsg = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("分析")))

        // 1) 先短后长：首次剥离时 baseKey 首行必须保留前置短项 + 尾段头块（0 缩高、无重建）
        val prePeelMsg = ChatMessage(
            id = "a-multi-peel",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("先查了一下代码结构。"),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(shortTail),
            ),
        )
        val preArtifact = parseToArtifactCached(shortTail, latex = false, cacheResult = false)
        val prePrep = mapOf("a-multi-peel" to PreparedMessage(prePeelMsg, prePeelMsg.parts, mapOf(2 to preArtifact), 0, inputs))
        val preTurns = computeTurnPresentations(listOf(userMsg, prePeelMsg), preparedMessages = prePrep, generating = true, config = config)
        val preBubbles = cache.resolve(listOf(userMsg, prePeelMsg), preTurns, prePrep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals(1, preBubbles.size)
        val baseKey = preBubbles[0].stableKey

        val msg = ChatMessage(
            id = "a-multi-peel",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("先查了一下代码结构。"),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(longTail),
            ),
        )
        val msgs = listOf(userMsg, msg)
        val tailArtifact = parseToArtifactCached(longTail, latex = false, cacheResult = false)
        val prep = mapOf("a-multi-peel" to PreparedMessage(msg, msg.parts, mapOf(2 to tailArtifact), 0, inputs))
        val turns = computeTurnPresentations(msgs, preparedMessages = prep, generating = true, config = config)
        val bubbles = cache.resolve(msgs, turns, prep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()

        assertTrue("Multi-step long streaming tail must peel into >= 2 seamless slices, got ${bubbles.size}", bubbles.size >= 2)
        assertEquals("First peeled row must preserve baseKey without height shrink", baseKey, bubbles.first().stableKey)
        val firstSlice = bubbles.first().slice as AssistantBubbleSlice.MarkdownBlocks
        assertEquals("First peeled row must retain leading prefix item to prevent scrollOffset truncation", 1, firstSlice.leadingItems.size)
        assertEquals("First peeled row must retain pre-peel tail head blocks", 3, firstSlice.blocks.size)
        assertTrue(bubbles.all { it.bubblePosition == BubbleGroupPosition.Solo })
        assertFalse(bubbles.first().openTop)
        assertTrue(bubbles.first().openBottom)
        assertEquals(ChatRowGap.None, bubbles.first().gapAfter)
        for (i in 1 until bubbles.lastIndex) {
            assertTrue(bubbles[i].openTop)
            assertTrue(bubbles[i].openBottom)
            assertEquals(ChatRowGap.None, bubbles[i].gapAfter)
        }
        assertTrue(bubbles.last().openTop)
        assertFalse(bubbles.last().openBottom)
        assertTrue(bubbles.none { shouldRevealAssistantBubbleRow(it) })

        // 2) 先长后短：步 1 长文已剥离后，再经工具追加步 2 短正文，严禁坍缩回 WholeBatch 或丢失原有切片 key
        val keysBeforeStep3 = bubbles.map { it.stableKey }
        val afterStep3Msg = ChatMessage(
            id = "a-multi-peel",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("先查了一下代码结构。"),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(longTail),
                ChatMessagePart.Tool("run_tests", "passed", running = false, toolCallId = "t2"),
                ChatMessagePart.Text("全部校验完毕。"),
            ),
        )
        val step3Msgs = listOf(userMsg, afterStep3Msg)
        val step3Prep = mapOf("a-multi-peel" to PreparedMessage(afterStep3Msg, afterStep3Msg.parts, mapOf(2 to tailArtifact), 0, inputs))
        val step3Turns = computeTurnPresentations(step3Msgs, preparedMessages = step3Prep, generating = true, config = config)
        val step3Bubbles = cache.resolve(step3Msgs, step3Turns, step3Prep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()

        assertEquals(
            "Appending a short trailing step after peeled prose MUST keep all existing peeled slices and append 1 tail slice",
            keysBeforeStep3.size + 1,
            step3Bubbles.size,
        )
        assertEquals(
            "Existing peeled slice keys must remain anchored at identical indices without collapsing to WholeBatch",
            keysBeforeStep3,
            step3Bubbles.take(keysBeforeStep3.size).map { it.stableKey },
        )
        assertTrue(step3Bubbles.none { shouldRevealAssistantBubbleRow(it) })
        assertTrue(step3Bubbles.last().openTop)
        assertFalse(step3Bubbles.last().openBottom)

        // 3) 先长再长：追尾第 3 步正文继续涨成超长流式长文时，同样原位无缝剥离，且原锚点切片与 tail 首行 key 零漂移
        val secondLongTail = (1..10).joinToString("\n\n") { "第二长段第 $it 节终章总结：验证同消息内第二个超长流式步骤依然支持原位无缝剥离而不塞入单条巨型辅助行。" }
        val step3TailKey = step3Bubbles.last().stableKey
        val afterStep4Msg = ChatMessage(
            id = "a-multi-peel",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("先查了一下代码结构。"),
                ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t1"),
                ChatMessagePart.Text(longTail),
                ChatMessagePart.Tool("run_tests", "passed", running = false, toolCallId = "t2"),
                ChatMessagePart.Text(secondLongTail),
                ChatMessagePart.Image("file:///tmp/reply_image_final.png"),
            ),
        )
        val secondTailArtifact = parseToArtifactCached(secondLongTail, latex = false, cacheResult = false)
        val step4Msgs = listOf(userMsg, afterStep4Msg)
        val step4Prep = mapOf(
            "a-multi-peel" to PreparedMessage(
                afterStep4Msg,
                afterStep4Msg.parts,
                mapOf(2 to tailArtifact, 4 to secondTailArtifact),
                0,
                inputs,
            ),
        )
        val step4Turns = computeTurnPresentations(step4Msgs, preparedMessages = step4Prep, generating = true, config = config)
        val step4Bubbles = cache.resolve(step4Msgs, step4Turns, step4Prep, generating = true, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue(
            "Second long trailing prose must peel into multiple slices plus tail:ri instead of collapsing, got ${step4Bubbles.size}",
            step4Bubbles.size >= keysBeforeStep3.size + 3,
        )
        assertEquals(keysBeforeStep3, step4Bubbles.take(keysBeforeStep3.size).map { it.stableKey })
        assertEquals("Second long segment head must preserve prior tail key", step3TailKey, step4Bubbles[keysBeforeStep3.size].stableKey)
        assertTrue(step4Bubbles.last().stableKey.endsWith("#s:tail:ri"))

        // 4) 定稿原位升格（generating: true -> false）：保持完整剥离拓扑、stableKey 序列与 openTop/openBottom 恒等不坍缩
        val settledTurns = computeTurnPresentations(step4Msgs, preparedMessages = step4Prep, generating = false, config = config)
        val settledBubbles = cache.resolve(step4Msgs, settledTurns, step4Prep, generating = false, newerCount = 0, hasUserMessage = true, config = config, readOnly = false)
            .filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals(step4Bubbles.map { it.stableKey }, settledBubbles.map { it.stableKey })
        assertEquals(step4Bubbles.map { it.openTop to it.openBottom }, settledBubbles.map { it.openTop to it.openBottom })

        // 5) 真实 Compose MessageList 挂载：打穿 ChatTimelineRowItems 的 leadingItems 渲染分支与剥离长文显示
        var liveMultiMsg by mutableStateOf(prePeelMsg)
        var liveMultiPrep by mutableStateOf(prePrep)
        compose.setContent {
            MioTheme {
                Box(Modifier.width(393.dp).height(760.dp)) {
                    MessageList(
                        messages = listOf(userMsg, liveMultiMsg),
                        preparedMessages = liveMultiPrep,
                        generation = MessageGenerationState(generating = true),
                        config = config,
                        innerPadding = PaddingValues(bottom = 48.dp),
                        sessionId = "s-leading-items-ui",
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("先查了一下代码结构。").assertIsDisplayed()
        compose.runOnIdle {
            liveMultiMsg = msg
            liveMultiPrep = prep
        }
        compose.waitForIdle()
        compose.onNodeWithText("先查了一下代码结构。").assertIsDisplayed()
        compose.onNodeWithText("第 1 段尾部长篇流式正文内容", substring = true).assertIsDisplayed()
    }

    @Test
    fun coldLoadMultiStepShortProseHistoryFlattensOnlyWhenCumulativeBlocksExceedThreshold() {
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val inputs = MarkdownDisplayInputs(latex = false, skin = null, macro = null, markdown = true)

        // 1) 负向防过拆：4 步超短单行汇报（总计 4 块 ≤ FlatSliceMinBlocks、0 重卡片）冷加载必须保持 1 个紧凑 WholeBatch，
        //    绝不可仅因 batch.items.size == 4 > 3 就强拆成 4 条 fillMaxWidth() 切片造成视觉拉宽与段距翻倍。
        val fourShortParts = listOf(
            ChatMessagePart.Text("先查文件。"),
            ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "s1"),
            ChatMessagePart.Text("找到了。"),
            ChatMessagePart.Tool("grep", "ok", running = false, toolCallId = "s2"),
            ChatMessagePart.Text("改好了。"),
            ChatMessagePart.Tool("run_tests", "ok", running = false, toolCallId = "s3"),
            ChatMessagePart.Text("已通过。"),
        )
        val fourShortMsg = ChatMessage("a-hist-four-short", ChatRole.Assistant, fourShortParts)
        val fourShortArtifacts = fourShortParts.mapIndexedNotNull { idx, part ->
            (part as? ChatMessagePart.Text)?.let { idx to parseToArtifactCached(it.content, latex = false, cacheResult = false) }
        }.toMap()
        val fourShortMsgs = listOf(
            ChatMessage("u-hist-four-short", ChatRole.User, listOf(ChatMessagePart.Text("简单查一下"))),
            fourShortMsg,
        )
        val fourShortPrep = mapOf(
            "a-hist-four-short" to PreparedMessage(fourShortMsg, fourShortMsg.parts, fourShortArtifacts, 0, inputs),
        )
        val fourShortRows = computeChatTimelineRows(
            fourShortMsgs,
            computeTurnPresentations(fourShortMsgs, preparedMessages = fourShortPrep, generating = false, config = config),
            preparedMessages = fourShortPrep,
            generating = false,
            hasUserMessage = true,
            config = config,
        )
        val fourShortBubbles = fourShortRows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals(
            "4-step one-liner history (4 blocks) must stay 1 compact WholeBatch instead of over-splitting into full-width slices",
            1,
            fourShortBubbles.size,
        )
        assertTrue(fourShortBubbles[0].slice is AssistantBubbleSlice.WholeBatch)
        assertFalse(fourShortBubbles[0].openTop)
        assertFalse(fourShortBubbles[0].openBottom)

        // 2) 正向累计拍平：仅 3 步（items.size == 3 ≤ FlatSliceMinSegments），但每步 3 段（真实解析共 9 块 > FlatSliceMinBlocks），
        //    必须真实触发累计块数分支并拍平为无缝 MarkdownSegment 切片（绝非空 artifacts 退化为 AuxiliaryItems）。
        val threeStepParts = buildList {
            for (step in 1..3) {
                add(
                    ChatMessagePart.Text(
                        "步骤 $step 第一段短结论。\n\n步骤 $step 第二段核对说明。\n\n步骤 $step 第三段收口结论。",
                    ),
                )
                if (step < 3) {
                    add(ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "t$step"))
                }
            }
        }
        val threeStepMsg = ChatMessage("a-hist-three-step", ChatRole.Assistant, threeStepParts)
        val threeStepArtifacts = threeStepParts.mapIndexedNotNull { idx, part ->
            (part as? ChatMessagePart.Text)?.let { idx to parseToArtifactCached(it.content, latex = false, cacheResult = false) }
        }.toMap()
        val threeStepMsgs = listOf(
            ChatMessage("u-hist-three-step", ChatRole.User, listOf(ChatMessagePart.Text("巡检全部模块"))),
            threeStepMsg,
        )
        val threeStepPrep = mapOf(
            "a-hist-three-step" to PreparedMessage(threeStepMsg, threeStepMsg.parts, threeStepArtifacts, 0, inputs),
        )
        val threeStepRows = computeChatTimelineRows(
            threeStepMsgs,
            computeTurnPresentations(threeStepMsgs, preparedMessages = threeStepPrep, generating = false, config = config),
            preparedMessages = threeStepPrep,
            generating = false,
            hasUserMessage = true,
            config = config,
        )

        val slices = threeStepRows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue(
            "Cold-loaded 3-step history (9 parsed blocks > 8) must flatten into >= 3 seamless MarkdownSegment slices, got ${slices.size}",
            slices.size >= 3,
        )
        assertTrue(
            "All flattened text slices must be MarkdownSegment (not unparsed AuxiliaryItems)",
            slices.all { it.slice is AssistantBubbleSlice.MarkdownSegment },
        )
        assertTrue(slices.all { it.bubblePosition == BubbleGroupPosition.Solo })
        assertFalse(slices.first().openTop)
        assertTrue(slices.first().openBottom)
        assertEquals(ChatRowGap.None, slices.first().gapAfter)
        for (i in 1 until slices.lastIndex) {
            assertTrue(slices[i].openTop)
            assertTrue(slices[i].openBottom)
            assertEquals(ChatRowGap.None, slices[i].gapAfter)
        }
        assertTrue(slices.last().openTop)
        assertFalse(slices.last().openBottom)

        // 3) 真重型块门槛（heavySegments > 3）：4 步各仅 1 个代码块（totalBlocks == 4 ≤ 8），必须拍平为 4 条 MarkdownSegment
        val fourCodeParts = (1..4).flatMap { step ->
            buildList {
                add(ChatMessagePart.Text("```kotlin\nval step$step = $step\n```"))
                if (step < 4) add(ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "code$step"))
            }
        }
        val fourCodeMsg = ChatMessage("a-hist-four-code", ChatRole.Assistant, fourCodeParts)
        val fourCodeArtifacts = fourCodeParts.mapIndexedNotNull { idx, part ->
            (part as? ChatMessagePart.Text)?.let { idx to parseToArtifactCached(it.content, latex = false, cacheResult = false) }
        }.toMap()
        val fourCodeMsgs = listOf(ChatMessage("u-hist-code", ChatRole.User, listOf(ChatMessagePart.Text("示例"))), fourCodeMsg)
        val fourCodePrep = mapOf("a-hist-four-code" to PreparedMessage(fourCodeMsg, fourCodeMsg.parts, fourCodeArtifacts, 0, inputs))
        val fourCodeBubbles = computeChatTimelineRows(
            fourCodeMsgs,
            computeTurnPresentations(fourCodeMsgs, preparedMessages = fourCodePrep, generating = false, config = config),
            preparedMessages = fourCodePrep,
            generating = false,
            hasUserMessage = true,
            config = config,
        ).filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals("4 single-CodeFence steps (heavySegments=4 > 3) must flatten into 4 slices", 4, fourCodeBubbles.size)
        assertTrue(fourCodeBubbles.all { it.slice is AssistantBubbleSlice.MarkdownSegment })

        // 4) 累计字符门槛（totalTextChars >= 2400 && totalSlices > 1）：2 步各 1 段长正文（totalBlocks == 2 ≤ 8）必须拍平为 2 切片
        val longPara = "长文本累计字符拍平验证段落内容。".repeat(85) // ~1360 chars -> 2 steps ~2720 >= 2400
        val twoLongCharParts = listOf(
            ChatMessagePart.Text(longPara),
            ChatMessagePart.Tool("read_file", "ok", running = false, toolCallId = "ch1"),
            ChatMessagePart.Text(longPara),
        )
        val twoLongCharMsg = ChatMessage("a-hist-chars", ChatRole.Assistant, twoLongCharParts)
        val twoLongCharArtifacts = twoLongCharParts.mapIndexedNotNull { idx, part ->
            (part as? ChatMessagePart.Text)?.let { idx to parseToArtifactCached(it.content, latex = false, cacheResult = false) }
        }.toMap()
        val twoLongCharMsgs = listOf(ChatMessage("u-hist-chars", ChatRole.User, listOf(ChatMessagePart.Text("长段"))), twoLongCharMsg)
        val twoLongCharPrep = mapOf("a-hist-chars" to PreparedMessage(twoLongCharMsg, twoLongCharMsg.parts, twoLongCharArtifacts, 0, inputs))
        val twoLongCharBubbles = computeChatTimelineRows(
            twoLongCharMsgs,
            computeTurnPresentations(twoLongCharMsgs, preparedMessages = twoLongCharPrep, generating = false, config = config),
            preparedMessages = twoLongCharPrep,
            generating = false,
            hasUserMessage = true,
            config = config,
        ).filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals("2 long single-paragraph steps (>= 2400 chars) must flatten into 2 slices", 2, twoLongCharBubbles.size)

        // 5) 退化单切片回退 WholeBatch：连续 4 个非文本媒体卡触发 heavySegments > 3 后仅合并成 1 条 aux，必须回退 WholeBatch
        val fourCardsMsg = ChatMessage(
            id = "a-hist-four-cards",
            role = ChatRole.Assistant,
            parts = (1..4).map { i ->
                ChatMessagePart.Tool("media_generate_video", """{"task_id":"v-$i","status":"done"}""", running = false, toolCallId = "tv-$i")
            },
        )
        val fourCardsMsgs = listOf(ChatMessage("u-hist-cards", ChatRole.User, listOf(ChatMessagePart.Text("生视频"))), fourCardsMsg)
        val fourCardsBubbles = computeChatTimelineRows(
            fourCardsMsgs,
            computeTurnPresentations(fourCardsMsgs, generating = false, config = config),
            generating = false,
            hasUserMessage = true,
            config = config,
        ).filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertEquals("4 consecutive non-text cards coalescing to 1 slice must fall back to WholeBatch", 1, fourCardsBubbles.size)
        assertTrue(fourCardsBubbles[0].slice is AssistantBubbleSlice.WholeBatch)
    }

    @Test
    fun nonTextVisibleBlocksStayInsideSingleBubbleInOrderAndPureProcessEmitsZeroBubbles() {
        val videoReceipt = """{"task_id":"vid-1","status":"done"}"""
        val comfyReceipt = """{"task_id":"img-1","status":"done"}"""
        val richMsg = ChatMessage(
            id = "a-media",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("开始生成多模态产物："),
                ChatMessagePart.Tool("media_generate_video", videoReceipt, running = false, toolCallId = "t-vid"),
                ChatMessagePart.Tool("media_generate_image_advanced", comfyReceipt, running = false, toolCallId = "t-img"),
                ChatMessagePart.A2ui(raw = """<a2ui-json>{"type":"createSurface","surfaceId":"s1"}</a2ui-json>"""),
                ChatMessagePart.McpApp(
                    serverId = "srv-1",
                    toolName = "chart_app",
                    resourceUri = "ui://chart",
                    title = "图表卡",
                ),
                ChatMessagePart.WebSearch(report = NativeSearchReport(channel = NativeWebSearch.OPENAI, used = true)),
                ChatMessagePart.Text("全部产物已生成完毕。"),
                ChatMessagePart.Image("file:///tmp/reply_image_tail.png"),
            ),
        )
        val pureProcMsg = ChatMessage(
            id = "a-pure-proc",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Thinking("仅思考", createdAt = 100L, finishedAt = 200L),
                ChatMessagePart.Tool("screenshot", "ok", running = false, toolCallId = "t-shot"),
                ChatMessagePart.Image("file:///tmp/tool_echo.png"),
            ),
        )
        val config = MessageDisplayConfig(markdownEnabled = true, latexEnabled = false, avatarSurge = false)
        val richMsgs = listOf(ChatMessage("u-rich", ChatRole.User, listOf(ChatMessagePart.Text("生成"))), richMsg)
        val richRows = computeChatTimelineRows(
            richMsgs,
            computeTurnPresentations(richMsgs, generating = false, config = config),
            generating = false,
            hasUserMessage = true,
            config = config,
        )
        val richPrepared = PreparedMessage.plain(richMsg, markdownEnabled = true, latexEnabled = false)
        val richReplyImg = richMsg.parts.lastOrNull { it is ChatMessagePart.Image } as? ChatMessagePart.Image
        val richBatches = extractAssistantBatches(richPrepared.blocks, replyImage = richReplyImg)
        assertEquals("All visible non-text blocks + Text + replyImage must stay in 1 single batch", 1, richBatches.size)
        val batchItems = richBatches[0].items
        assertEquals(7, batchItems.size)
        assertTrue((batchItems[0] as AssistantBodyItem.Content).block.part is ChatMessagePart.Text)
        assertEquals(MediaTaskCardKind.VIDEO, (batchItems[1] as AssistantBodyItem.MediaTool).kind)
        assertEquals(MediaTaskCardKind.COMFY_IMAGE, (batchItems[2] as AssistantBodyItem.MediaTool).kind)
        assertTrue((batchItems[3] as AssistantBodyItem.Content).block.part is ChatMessagePart.A2ui)
        assertTrue((batchItems[4] as AssistantBodyItem.Content).block.part is ChatMessagePart.McpApp)
        assertTrue((batchItems[5] as AssistantBodyItem.Content).block.part is ChatMessagePart.WebSearch)
        assertTrue((batchItems[6] as AssistantBodyItem.Content).block.part is ChatMessagePart.Text)
        assertEquals("file:///tmp/reply_image_tail.png", richBatches[0].replyImage?.url)

        val richBubbles = richRows.filterIsInstance<ChatTimelineRow.AssistantBubble>()
        assertTrue("Rich message must emit >= 1 seamless slices of a single Solo bubble", richBubbles.isNotEmpty())
        assertTrue(richBubbles.all { it.bubblePosition == BubbleGroupPosition.Solo })
        assertFalse(richBubbles.first().openTop)
        assertFalse(richBubbles.last().openBottom)
        for (i in 0 until richBubbles.lastIndex) {
            assertTrue("Seamless slice $i must stay openBottom", richBubbles[i].openBottom)
            assertTrue("Seamless slice ${i + 1} must stay openTop", richBubbles[i + 1].openTop)
            assertEquals("Seamless slice $i must have 0dp gap", ChatRowGap.None, richBubbles[i].gapAfter)
        }
        val flattenedItems = richBubbles.flatMap { row ->
            when (val slice = row.slice) {
                is AssistantBubbleSlice.WholeBatch -> slice.items
                is AssistantBubbleSlice.AuxiliaryItems -> slice.items
                else -> emptyList()
            }
        }
        assertEquals(batchItems.map { it.key }, flattenedItems.map { it.key })
        val flattenedReplyImg = richBubbles.mapNotNull { row ->
            when (val slice = row.slice) {
                is AssistantBubbleSlice.WholeBatch -> slice.replyImage
                is AssistantBubbleSlice.AuxiliaryItems -> slice.replyImage
                else -> null
            }
        }.singleOrNull()
        assertEquals("file:///tmp/reply_image_tail.png", flattenedReplyImg?.url)

        val pureMsgs = listOf(ChatMessage("u-pure", ChatRole.User, listOf(ChatMessagePart.Text("静默检查"))), pureProcMsg)
        val pureRows = computeChatTimelineRows(
            pureMsgs,
            computeTurnPresentations(pureMsgs, generating = false, config = config),
            generating = false,
            hasUserMessage = true,
            config = config,
        )
        assertTrue(
            "Pure-process turn with tool-echo image must emit 0 AssistantBubble rows",
            pureRows.filterIsInstance<ChatTimelineRow.AssistantBubble>().isEmpty(),
        )
    }
}

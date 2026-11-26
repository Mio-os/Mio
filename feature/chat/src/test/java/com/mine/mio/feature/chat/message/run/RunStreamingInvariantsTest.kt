package com.mine.mio.feature.chat.message.run

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageList
import com.mine.mio.feature.chat.message.bottomAnchorPadding
import com.mine.mio.feature.chat.message.parts.richtext.LocalChatProjector
import com.mine.mio.feature.chat.message.presentation.ChatPresentationProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 逐帧底线回归门（锁死 2026-11-26 真机暴露的三条致命回归）：
 * 1) 发送后等待首字期间绝不渲染空 RunBubble 占位、绝不闪现操作栏；
 * 2) 流式正文跨 2,000 字时逐帧单调递增，绝不回退/消失，也不锁死到生成结束才吐出；
 * 3) 发送新消息与首 token 到达时，新尾气泡在首帧零高落位，绝不冲穿底锚线砸进输入栏区域。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RunStreamingInvariantsTest {
    @get:Rule val compose = createComposeRule()
    private val projector = ChatPresentationProjector()

    @Test
    fun waitingForFirstTokenRendersZeroEmptyRunBubbleAndZeroFooterFlash() {
        var messages by mutableStateOf(
            listOf(ChatMessage("u0", ChatRole.User, listOf(ChatMessagePart.Text("你好")))),
        )
        var generating by mutableStateOf(false)
        var awaiting by mutableStateOf(false)
        var sentId by mutableStateOf<String?>(null)

        compose.mainClock.autoAdvance = false
        mount(
            messages = { messages },
            generating = { generating },
            awaiting = { awaiting },
            sentMessageId = { sentId },
        )
        repeat(6) { frame() }
        assertEquals(0, compose.onAllNodesWithContentDescription("折叠整轮").fetchSemanticsNodes().size)

        // 模拟点击发送：同步追加用户消息 + 空 parts 助手占位，Frame 0 时 generating 仍为 false
        compose.runOnIdle {
            messages = messages +
                ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("请帮我分析"))) +
                ChatMessage("a1", ChatRole.Assistant, emptyList(), runId = "run-a1")
            awaiting = true
            sentId = "u1"
        }
        repeat(4) { frame() }
        assertEquals("等待首字期间绝不渲染空 RunBubble", 0, compose.onAllNodesWithContentDescription("折叠整轮").fetchSemanticsNodes().size)

        // 内核启动后 generating 翻 true，仍无任何内容 -> 依然 0 个 RunBubble
        compose.runOnIdle { generating = true }
        repeat(4) { frame() }
        assertEquals("generating=true 但 parts 为空时仍绝不渲染空 RunBubble", 0, compose.onAllNodesWithContentDescription("折叠整轮").fetchSemanticsNodes().size)

        // 首 token 到达 -> 此时才出现 1 个 RunBubble
        compose.runOnIdle {
            messages = messages.dropLast(1) + ChatMessage("a1", ChatRole.Assistant, listOf(ChatMessagePart.Text("好的，开始分析。")), runId = "run-a1")
            awaiting = false
        }
        repeat(8) { frame() }
        assertEquals(1, compose.onAllNodesWithContentDescription("折叠整轮").fetchSemanticsNodes().size)
    }

    @Test
    fun streamingPast2000CharsStaysMonotonicAndProgressesBeforeCompletion() {
        val user = ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("写一篇长文")))
        var messages by mutableStateOf(listOf(user))
        var generating by mutableStateOf(true)
        var awaiting by mutableStateOf(true)
        lateinit var root: RootForTest

        compose.mainClock.autoAdvance = false
        mount(
            messages = { messages },
            generating = { generating },
            awaiting = { awaiting },
            onRoot = { root = it },
        )
        repeat(4) { frame() }

        // 模拟高频流式输出（每拍追加 ~45 可见字，共 68 段 ≈ 3,000+ 可见字，跨越 2,000 字阈值），同时底部 token 持续递增
        val sb = StringBuilder()
        var maxVisibleLen = 0
        var chunkIndex = 0
        repeat(68) { step ->
            chunkIndex++
            sb.append("段落${step}：这是用于验证超两千字流式渲染绝不回退绝不消失且单调递增的连续正文内容，编号#${step}。\n\n")
            val textNow = sb.toString()
            compose.runOnIdle {
                awaiting = false
                messages = listOf(
                    user,
                    ChatMessage(
                        id = "a1",
                        role = ChatRole.Assistant,
                        parts = listOf(ChatMessagePart.Text(textNow)),
                        runId = "run-long",
                        usage = TokenUsage(promptTokens = 500, completionTokens = chunkIndex * 40),
                        stats = GenerationStats(requestCount = 1, modelTimeMs = (step + 1) * 120L),
                    ),
                )
            }
            repeat(3) {
                frame()
                val visibleLen = visibleAssistantBodyChars(root)
                assertTrue(
                    "流式正文在 step=$step (源=${textNow.length}字) 发生回退或消失: visible=$visibleLen < prevMax=$maxVisibleLen",
                    visibleLen >= maxVisibleLen,
                )
                if (visibleLen > maxVisibleLen) maxVisibleLen = visibleLen
            }
        }

        // 在 generating 仍为 true（尚未结束！）时，后台非取消编译必须已推进到远超 2,000 字
        compose.waitUntil(10_000) {
            frame()
            val len = visibleAssistantBodyChars(root)
            assertTrue("排空期发生正文回退: $len < $maxVisibleLen", len >= maxVisibleLen)
            if (len > maxVisibleLen) maxVisibleLen = len
            len > 2_400
        }
        assertTrue("未结束前正文应持续增长超过 2,400 字，实测=$maxVisibleLen", maxVisibleLen > 2_400)

        // 结束生成后，终态也绝不回退
        compose.runOnIdle { generating = false }
        repeat(10) {
            frame()
            val len = visibleAssistantBodyChars(root)
            assertTrue("终态收尾发生正文回退: $len < $maxVisibleLen", len >= maxVisibleLen)
            if (len > maxVisibleLen) maxVisibleLen = len
        }
    }

    @Test
    fun sendingAndFirstTokenNeverOvershootBelowBottomAnchor() {
        val history = (0..18).map { i ->
            ChatMessage("h$i", if (i % 2 == 0) ChatRole.User else ChatRole.Assistant, listOf(ChatMessagePart.Text("历史消息段落 $i 内容占位")))
        }
        var messages by mutableStateOf(history)
        var generating by mutableStateOf(false)
        var awaiting by mutableStateOf(false)
        var sentId by mutableStateOf<String?>(null)
        lateinit var root: RootForTest
        var anchorY = 0f

        compose.mainClock.autoAdvance = false
        mount(
            messages = { messages },
            generating = { generating },
            awaiting = { awaiting },
            sentMessageId = { sentId },
            padding = PaddingValues(bottom = 80.dp),
            onRoot = { root = it },
            onAnchor = { anchorY = it },
        )
        repeat(12) { frame() }

        // 发送新消息（此时已在底部 Following）
        val newUser = ChatMessage("u_new", ChatRole.User, listOf(ChatMessagePart.Text("新发一条测试消息，检查是否冲底")))
        val emptyReply = ChatMessage("a_new", ChatRole.Assistant, emptyList(), runId = "run-new")
        compose.runOnIdle {
            messages = history + newUser + emptyReply
            awaiting = true
            sentId = "u_new"
        }
        repeat(8) { f ->
            frame()
            val maxBottom = maxPlacedTextBottom(root)
            assertTrue("发送后第 $f 帧发生冲底: maxBottom=$maxBottom > anchorY=$anchorY", maxBottom <= anchorY + 4f)
        }

        // 首 token 到达：新 RunBubble 进场同样绝不冲底
        compose.runOnIdle {
            generating = true
            awaiting = false
            messages = history + newUser + ChatMessage("a_new", ChatRole.Assistant, listOf(ChatMessagePart.Text("收到，这是第一句回复。")), runId = "run-new")
        }
        repeat(12) { f ->
            frame()
            val maxBottom = maxPlacedTextBottom(root)
            assertTrue("首 token 第 $f 帧发生冲底: maxBottom=$maxBottom > anchorY=$anchorY", maxBottom <= anchorY + 4f)
        }
    }

    private fun mount(
        messages: () -> List<ChatMessage>,
        generating: () -> Boolean,
        awaiting: () -> Boolean,
        sentMessageId: () -> String? = { null },
        padding: PaddingValues = PaddingValues(0.dp),
        onRoot: (RootForTest) -> Unit = {},
        onAnchor: (Float) -> Unit = {},
    ) {
        compose.setContent {
            CompositionLocalProvider(LocalChatProjector provides projector) {
                MioTheme {
                    val view = LocalView.current as RootForTest
                    val bottomPadPx = with(LocalDensity.current) { bottomAnchorPadding(padding).toPx() }
                    SideEffect {
                        onRoot(view)
                        onAnchor(view.semanticsOwner.unmergedRootSemanticsNode.size.height - bottomPadPx)
                    }
                    Box(Modifier.fillMaxSize()) {
                        MessageList(
                            messages = messages(),
                            generating = generating(),
                            awaitingFirstToken = awaiting(),
                            versions = emptyMap(),
                            onRegenerate = {},
                            onSwipeVersion = { _, _ -> },
                            onDelete = {},
                            onEdit = { _, _ -> },
                            innerPadding = padding,
                            config = MessageDisplayConfig(assistantName = "Mio", markdownEnabled = true, latexEnabled = false, tokenStats = true),
                            sessionId = "inv-session",
                            savedScroll = null,
                            sentMessageId = sentMessageId(),
                        )
                    }
                }
            }
        }
    }

    private fun visibleAssistantBodyChars(root: RootForTest): Int = compose.runOnUiThread {
        val tree = root.semanticsOwner.unmergedRootSemanticsNode
        flatten(tree)
            .filter { node -> generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } }
            .mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { s -> s.text } }
            .filter { it.contains("段落") }
            .sumOf { it.length }
    }

    private fun maxPlacedTextBottom(root: RootForTest): Float = compose.runOnUiThread {
        val tree = root.semanticsOwner.unmergedRootSemanticsNode
        flatten(tree)
            .filter { node ->
                node.config.getOrNull(SemanticsProperties.Text) != null &&
                    generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced } &&
                    node.boundsInRoot.height > 0f
            }
            .map { it.boundsInRoot.bottom }
            .maxOrNull() ?: 0f
    }

    private fun flatten(node: SemanticsNode): Sequence<SemanticsNode> =
        sequenceOf(node) + node.children.asSequence().flatMap(::flatten)

    private fun frame() {
        compose.runOnUiThread { Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }
}

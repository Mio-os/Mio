package com.mine.mio.feature.chat.message.presentation

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.message.InlineSelectionLifecycle
import com.mine.mio.feature.chat.message.LocalMessageInteraction
import com.mine.mio.feature.chat.message.MessageInteraction
import com.mine.mio.feature.chat.message.MessageInteractionState
import com.mine.mio.feature.chat.message.MessageSelectionBody
import com.mine.mio.feature.chat.message.NativeMessageSelection
import com.mine.mio.feature.chat.message.NativeMessageSelectionAdapter
import com.mine.mio.feature.chat.message.document.CompletionMode
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.document.SourceSpan
import com.mine.mio.feature.chat.message.inlineSelectionText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 既有局部能力回归，不构成 K2 过门证据：
// M1：RowKey+纯文本对的可见范围程序选字与全文复制覆盖；未测真实 ChatRow 跨离屏部分选区。
// M2：纯几何归组函数；未测实际 Haze 节点或同帧布局。
// M3/M4：游标与手造摆放事实的协议判断；真实布局另见 ChatLayoutPlacementTest/ChatRowK2SceneTest。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Step2FeasibilityGatesTest {

    @get:Rule val compose = createComposeRule()

    @Test
    fun `M1_可见纯文本正反选与全选复制覆盖_不等同离屏部分选择`() {
        val blocks = (1..30).map { "Flat row $it content." }
        val msg1 = ChatMessage("m1", ChatRole.Assistant, listOf(ChatMessagePart.Text(blocks.joinToString("\n\n"))))
        val msg2 = ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Text("Neighbour message.")))
        val rows = buildList {
            // m1 头部（非正文，必须 DisableSelection）
            add(RowKey("m1", PartKey.Body(0), "hdr") to ("Header M1" to false))
            blocks.forEachIndexed { idx, text ->
                add(RowKey("m1", PartKey.Body(0), "blk-$idx") to (text to true))
            }
            add(RowKey("m2", PartKey.Body(0), "blk-0") to ("Neighbour message." to true))
        }
        val state = MessageInteractionState()
        val listState = LazyListState()
        lateinit var clipboard: Clipboard
        var copied = ""

        compose.setContent {
            MioTheme {
                val original = LocalClipboard.current
                val recording = remember(original) {
                    object : Clipboard by original {
                        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                            copied = clipEntry?.clipData?.getItemAt(0)?.text.toString()
                        }
                    }
                }
                CompositionLocalProvider(
                    LocalClipboard provides recording,
                    LocalMessageInteraction provides state,
                ) {
                    val adapter = remember(recording, state) {
                        NativeMessageSelectionAdapter(recording, null, null, state, "Select all")
                    }
                    SideEffect { clipboard = adapter.clipboard }
                    NativeMessageSelection(state) {
                        LazyColumn(Modifier.height(220.dp), state = listState) {
                            items(rows, key = { it.first.toString() }) { (rowKey, pair) ->
                                val (text, selectableBody) = pair
                                val ownerMessage = if (rowKey.messageId == "m1") msg1 else msg2
                                val activeSelecting = (state.active as? MessageInteraction.Selecting)?.message?.id == ownerMessage.id
                                if (!selectableBody || !activeSelecting) {
                                    DisableSelection { BasicText(text, Modifier.fillMaxWidth()) }
                                } else {
                                    val sel = inlineSelectionText(androidx.compose.ui.text.AnnotatedString(text))
                                    BasicText(
                                        text = sel?.text ?: androidx.compose.ui.text.AnnotatedString(text),
                                        modifier = Modifier.fillMaxWidth().then(sel?.modifier ?: Modifier),
                                        onTextLayout = sel?.onTextLayout ?: {},
                                    )
                                }
                            }
                        }
                    }
                    InlineSelectionLifecycle(state, listState)
                }
            }
        }

        // 启动 m1 原位选择
        compose.runOnIdle {
            state.open(rows[1].first.toString(), IntOffset.Zero, Offset.Unspecified)
            state.select(
                state.active as MessageInteraction.Menu,
                msg1,
                MessageSelectionBody(listOf(blocks.joinToString("\n\n")), markdownEnabled = false, latexEnabled = false),
            )
        }
        compose.mainClock.advanceTimeBy(100)

        // 1) 跨前 2 个扁平行正选与反选，且不包含 Header M1 或 Neighbour message
        compose.runOnIdle {
            val registered = state.selection.getSelectableTexts().map { it.text }
            assertFalse("Header 不应进入选区注册", "Header M1" in registered)
            assertFalse("相邻消息不应进入选区注册", "Neighbour message." in registered)
            val from = blocks[0].length - 4
            val to = blocks[0].length + 4
            state.selection.select(TextRange(from, to))
            assertEquals(listOf(blocks[0].takeLast(4), blocks[1].take(4)), state.selection.selectedTexts.map { it.text })
            state.selection.select(TextRange(to, from))
            assertEquals(listOf(blocks[0].takeLast(4), blocks[1].take(4)), state.selection.selectedTexts.map { it.text })
        }

        // 2) 全选复制完整离屏文档（远超当前可见行）
        compose.runOnIdle {
            val owner = state.active as MessageInteraction.Selecting
            owner.selectAll(state.selection)
            assertTrue("Lazy 虚拟化未展开全部 30 行", state.selection.selectedTexts.size < blocks.size)
        }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("sel", "visible"))) }
        assertEquals(blocks.joinToString("\n\n"), copied)

        // 3) 缩回部分选区 → 撤销全选标记，只复制部分文本
        compose.runOnIdle { state.selection.select(TextRange(0, 8)) }
        runBlocking { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("sel", "Flat row"))) }
        assertEquals("Flat row", copied)
    }

    @Test
    fun `M2_D3共享表面将同泡连续扁平行合为单面_不合并透明区_视口切口正确置open边`() {
        val bodyDec0 = GroupDecoration("m1", SurfaceRole.ASSISTANT_BODY, 0, isFirstInSurface = true, isLastInSurface = false)
        val bodyDec1 = GroupDecoration("m1", SurfaceRole.ASSISTANT_BODY, 0, isFirstInSurface = false, isLastInSurface = false)
        val bodyDec2 = GroupDecoration("m1", SurfaceRole.ASSISTANT_BODY, 0, isFirstInSurface = false, isLastInSurface = true)
        val noneDec = GroupDecoration("m1", SurfaceRole.NONE, 0, isFirstInSurface = true, isLastInSurface = true)
        val m2Body = GroupDecoration("m2", SurfaceRole.USER_BUBBLE, 0, isFirstInSurface = true, isLastInSurface = true)

        // 场景 A：m1 顶部被滚出视口（首可见为 bodyDec1，且 top=-40），中间 2 个连续行合并为 1 个底面；
        // 透明 actions 隔断后接 m2 独立气泡。
        val segments = computeVisibleSurfaceSegments(
            items = listOf(
                VisibleSurfaceItem(bodyDec1, topPx = -40, bottomPx = 120, leftPx = 16, widthPx = 900),
                VisibleSurfaceItem(bodyDec2, topPx = 120, bottomPx = 280, leftPx = 16, widthPx = 900),
                VisibleSurfaceItem(noneDec, topPx = 280, bottomPx = 330, leftPx = 16, widthPx = 900),
                VisibleSurfaceItem(m2Body, topPx = 350, bottomPx = 920, leftPx = 100, widthPx = 800),
            ),
            viewportTopPx = 0,
            viewportBottomPx = 800,
        )

        // D2 会创建 3 个表面节点；D3 仅创建 2 个（m1 正文合为 1 个，m2 独立 1 个）
        assertEquals(2, segments.size)
        val s1 = segments[0]
        assertEquals("m1", s1.key.surfaceOwnerId)
        assertEquals(0, s1.topPx) // 严控视口上界
        assertEquals(280, s1.heightPx)
        assertTrue("顶部滚出视口必须 openTop=true（禁画假圆角）", s1.openTop)
        assertFalse("底部是真实末行且在视口内，保留真实底圆角", s1.openBottom)

        val s2 = segments[1]
        assertEquals("m2", s2.key.surfaceOwnerId)
        assertEquals(350, s2.topPx)
        assertEquals(450, s2.heightPx) // 严控视口下界（800 - 350），绝不离屏无限扩张
        assertFalse(s2.openTop)
        assertTrue("底部超视口必须 openBottom=true", s2.openBottom)

        // 场景 B：同一消息内 3 行全部可见 → 1 个底面，openTop=false & openBottom=false
        val whole = computeVisibleSurfaceSegments(
            items = listOf(
                VisibleSurfaceItem(bodyDec0, topPx = 10, bottomPx = 60, leftPx = 16, widthPx = 900),
                VisibleSurfaceItem(bodyDec1, topPx = 60, bottomPx = 110, leftPx = 16, widthPx = 900),
                VisibleSurfaceItem(bodyDec2, topPx = 110, bottomPx = 160, leftPx = 16, widthPx = 900),
            ),
            viewportTopPx = 0,
            viewportBottomPx = 800,
        )
        assertEquals(1, whole.size)
        assertFalse(whole[0].openTop)
        assertFalse(whole[0].openBottom)
        assertEquals(150, whole[0].heightPx)
    }

    @Test
    fun `M3_M4_游标预算与终态排空_布局桥手造事实的版本判断`() = runBlocking {
        // M3 游标：突发 2000 字 + 网络已终态 → 首帧不倾倒全文，多帧平滑排空后才转 TERMINAL
        val burst = (1..40).joinToString("\n") { "line $it: ${"a".repeat(45)}" }
        val cursor = PresentationCursor(ConsumerKey("main", 1L))
        var frameNs = 16_000_000L
        val first = cursor.advanceFrame(burst, frameNs, networkTerminal = true)
        assertTrue("首帧不得一次倾倒多屏全文", first.revealedLength in 1..200)
        assertEquals(CompletionMode.STREAMING_REPAIR, first.completionMode)
        assertTrue(first.hasBacklog)

        var step = first
        var frames = 1
        while (step.hasBacklog && frames < 500) {
            frameNs += 16_000_000L
            step = cursor.advanceFrame(burst, frameNs, networkTerminal = true)
            frames++
        }
        assertFalse(step.hasBacklog)
        assertEquals(burst.length, step.revealedLength)
        assertEquals(CompletionMode.TERMINAL, step.completionMode)

        // M4 布局桥：段落变表格保持 RowKey；旧 payloadRevision 不得提前确认；新用户意图作废旧恢复
        val consumer = ConsumerKey("main", 2L)
        val bridge = ChatLayoutBridge(consumer)
        val rowKey = RowKey("m1", PartKey.Body(0), "slot-0")
        val target = bridge.beginRecovery(
            messageId = "m1",
            chainEpoch = 1L,
            targetSourceRevision = 10L,
            targetS1Length = 300,
            readAnchor = ReadAnchor("m1", PartKey.Body(0), "slot-0", SourceSpan(0, 50)),
            wasFollowing = true,
            requiredRows = mapOf(rowKey to 10L),
        )
        bridge.onPresentationPublished(10L)
        // 旧稿（revision=8，同尺寸）摆放 → 拒绝确认
        bridge.beginLayoutPass(800)
        bridge.reportRowPlaced(PlacedRowFact(rowKey, actualPayloadRevision = 8L, topPx = 0, bottomPx = 140, naturalHeightPx = 140))
        assertNull(bridge.evaluateLayoutPass(viewportHeightPx = 800))
        assertTrue(bridge.isRecoveryPending)

        // 真实新稿（revision=10）摆放 → 确认恢复
        bridge.beginLayoutPass(800)
        bridge.reportRowPlaced(PlacedRowFact(rowKey, actualPayloadRevision = 10L, topPx = 0, bottomPx = 220, naturalHeightPx = 220))
        val receipt = bridge.evaluateLayoutPass(viewportHeightPx = 800)
        assertNotNull(receipt)
        assertEquals(target.recoveryToken, receipt!!.recoveryToken)
        assertFalse(bridge.isRecoveryPending)


    }
}

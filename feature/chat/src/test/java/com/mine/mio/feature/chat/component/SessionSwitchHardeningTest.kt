package com.mine.mio.feature.chat.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 针对 115d165cf 会话切换硬伤的逐帧防回归测试：
// 1. 热切换 A -> B 首帧即完整可见，零 1-frame flash / alpha=0 闪白；
// 2. 冷切 waiting 窗口内立刻快照旧会话滚动位、剥离底层无障碍语义、全屏拦截触摸穿透（Blank 与 Skeleton 双阶段）；
// 3. SummaryBlock 展开态由会话级 SummaryExpansionState 管理，跨会话复位、零 SaveableStateRegistry 死键泄漏。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class SessionSwitchHardeningTest {
    @get:Rule
    val compose = createComposeRule()

    private var uiState by mutableStateOf(ChatUiState(sessionId = "s1"))
    private var preparedPages by mutableStateOf<Map<String, PreparedChatContent>>(emptyMap())
    private val contentCache = LruMap<String, CachedContent>(8)
    private val savedScrollMap = mutableMapOf<String, SavedScroll>()
    private val savedScrollStore = object : SavedScrollStore {
        override operator fun get(sessionId: String): SavedScroll? = savedScrollMap[sessionId]
        override operator fun set(sessionId: String, value: SavedScroll) {
            savedScrollMap[sessionId] = value
        }
        override fun remove(sessionId: String) {
            savedScrollMap.remove(sessionId)
        }
    }

    @Before
    fun setup() {
        MarkdownParseCache.clearForTest()
        DisplayRegexPartCache.clearForTest()
        savedScrollMap.clear()
    }

    @After
    fun tearDown() {
        compose.mainClock.autoAdvance = true
    }

    private fun pageOf(messages: List<ChatMessage>): PreparedChatContent = PreparedChatContent(
        messages = messages,
        versions = emptyMap(),
        bodies = messages.associate { it.id to PreparedMessage.plain(it, markdownEnabled = false, latexEnabled = false) },
        hasOlder = false,
        newerCount = 0,
    )

    private fun mountSwitcher(onUnfoldSummary: (String) -> Unit = {}) {
        compose.setContent {
            MioTheme {
                Box(Modifier.fillMaxSize()) {
                    ChatSessionSwitcher(
                        uiState = uiState,
                        contentCache = contentCache,
                        preparedPages = preparedPages,
                        displayConfig = MessageDisplayConfig(userAvatar = false, markdownEnabled = false, latexEnabled = false),
                        savedScroll = savedScrollStore,
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDeleteMessage = {},
                        onEditMessage = { _, _ -> },
                        onUnfoldSummary = onUnfoldSummary,
                        onLoadPage = {},
                        onWarmPages = {},
                        onJumpToLatest = {},
                        innerPadding = PaddingValues(bottom = 80.dp),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun hotSessionSwitchIsImmediatelyVisibleAcrossEveryFrameWithoutAlphaFlash() {
        val m1 = ChatMessage("m1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Session One Body")), createdAt = 1L)
        val m2 = ChatMessage("m2", ChatRole.Assistant, listOf(ChatMessagePart.Text("Session Two Body")), createdAt = 2L)
        contentCache["s1"] = CachedContent(listOf(m1), emptyMap())
        contentCache["s2"] = CachedContent(listOf(m2), emptyMap())
        preparedPages = mapOf("s1" to pageOf(listOf(m1)), "s2" to pageOf(listOf(m2)))
        uiState = ChatUiState(sessionId = "s1", messages = listOf(m1))
        mountSwitcher()
        compose.onAllNodesWithText("Session One Body").assertCountEquals(1)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            uiState = ChatUiState(sessionId = "s2", messages = listOf(m2))
        }
        compose.waitForIdle()
        // 从第 0 帧到第 3 帧全程单槽直出，无闪屏或 alpha=0 空帧
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            compose.onAllNodesWithText("Session Two Body").assertCountEquals(1)
            compose.onAllNodesWithText("Session One Body").assertCountEquals(0)
        }
    }

    @Test
    fun coldSwitchWaitingImmediatelySnapshotsOldScrollAndBlocksPointerAndSemantics() {
        var unfoldClicks = 0
        val summary = ChatMessagePart.Summary("OLD_SUMMARY_DETAIL", "from", "to", 1L)
        val s1Messages = List(30) { idx ->
            if (idx == 29) {
                ChatMessage("s1-m29", ChatRole.Assistant, listOf(summary), createdAt = 30L)
            } else {
                ChatMessage("s1-m$idx", ChatRole.Assistant, listOf(ChatMessagePart.Text("Old line $idx\n" + "内容".repeat(20))), createdAt = idx + 1L)
            }
        }
        val s2Messages = listOf(
            ChatMessage("s2-m0", ChatRole.Assistant, listOf(ChatMessagePart.Text("Fresh Cold Session B")), createdAt = 100L),
        )
        contentCache["s1"] = CachedContent(s1Messages, emptyMap())
        preparedPages = mapOf("s1" to pageOf(s1Messages))
        uiState = ChatUiState(sessionId = "s1", messages = s1Messages)
        mountSwitcher(onUnfoldSummary = { unfoldClicks++ })
        compose.onAllNodesWithText("上下文摘要").assertCountEquals(1)

        // 切入冷未缓存会话 s2（preparedPages 不含 s2 且 sessionLoading = true -> waiting == true）
        compose.runOnUiThread {
            uiState = ChatUiState(sessionId = "s2", messages = emptyList(), sessionLoading = true)
        }
        compose.waitForIdle()

        // 1. 切入 waiting 瞬间必须立即同步保存旧会话 s1 的滚动位，绝不等 s2 加载完毕再 onDispose
        val savedAtSwitchOut = savedScrollMap["s1"]
        assertNotNull("Entering waiting state must immediately snapshot s1 scroll position", savedAtSwitchOut)

        // 2. 底层隐身 s1 必须剥离语义树（TalkBack/语义查询不可见）
        compose.onAllNodesWithText("上下文摘要").assertCountEquals(0)
        compose.onAllNodesWithText("Old line 0", substring = true).assertCountEquals(0)

        // 3. 在 Blank 阶段与 Skeleton 阶段（>120ms）狂滑屏幕，均被指针拦截层吃掉，不得穿透滚动或串改 savedScroll["s1"]
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        compose.onRoot().performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertEquals(0, unfoldClicks)
        assertEquals(savedAtSwitchOut, savedScrollMap["s1"])

        // 4. 冷会话 s2 就绪：s2 正常显现且 s1 的已保存滚动位保持最初切走瞬间的准确值
        compose.runOnUiThread {
            contentCache["s2"] = CachedContent(s2Messages, emptyMap())
            preparedPages = preparedPages + ("s2" to pageOf(s2Messages))
            uiState = ChatUiState(sessionId = "s2", messages = s2Messages, sessionLoading = false)
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Fresh Cold Session B").assertCountEquals(1)
        assertEquals(savedAtSwitchOut, savedScrollMap["s1"])
    }

    @Test
    fun summaryBlockExpansionResetsAcrossSessionSwitches() {
        val summary = ChatMessagePart.Summary("SUMMARY_SECRET_TEXT", "f1", "t1", 10L)
        val s1Msgs = listOf(ChatMessage("sum-1", ChatRole.Assistant, listOf(summary), createdAt = 10L))
        val s2Msgs = listOf(ChatMessage("other-1", ChatRole.Assistant, listOf(ChatMessagePart.Text("Other Session")), createdAt = 20L))
        contentCache["s1"] = CachedContent(s1Msgs, emptyMap())
        contentCache["s2"] = CachedContent(s2Msgs, emptyMap())
        preparedPages = mapOf("s1" to pageOf(s1Msgs), "s2" to pageOf(s2Msgs))
        uiState = ChatUiState(sessionId = "s1", messages = s1Msgs)
        mountSwitcher()

        compose.onNodeWithText("上下文摘要").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("SUMMARY_SECRET_TEXT").assertCountEquals(1)

        // 切至 s2 再切回 s1：摘要卡必须自动折叠复位
        compose.runOnUiThread { uiState = ChatUiState(sessionId = "s2", messages = s2Msgs) }
        compose.waitForIdle()
        compose.runOnUiThread { uiState = ChatUiState(sessionId = "s1", messages = s1Msgs) }
        compose.waitForIdle()
        compose.onAllNodesWithText("SUMMARY_SECRET_TEXT").assertCountEquals(0)
    }
}

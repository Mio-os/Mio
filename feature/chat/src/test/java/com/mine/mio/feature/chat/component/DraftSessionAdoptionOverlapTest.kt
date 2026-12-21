package com.mine.mio.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.contentui.render.MarkdownParseCache
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.DisplayRegexPartCache
import com.mine.mio.feature.chat.pipeline.PreparedChatContent
import com.mine.mio.feature.chat.pipeline.PreparedMessage
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 新会话首发转正（null -> realId）与跨会话退场逐帧防重影回归测试：
// 1. null -> realId 首发转正沿用同一逻辑槽位实例，逐帧全程只有 1 个气泡、1 个复制按钮、0 个重试按钮；
// 2. 生成中会话 s1 切向 s2 的退场淡出帧内，s1 旧槽冻结 generation 快照，绝不凭空冒出重试按钮。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
class DraftSessionAdoptionOverlapTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var context: Context
    private var uiState by mutableStateOf(ChatUiState(sessionId = null))
    private var preparedPages by mutableStateOf<Map<String, PreparedChatContent>>(emptyMap())
    private val contentCache = LruMap<String, CachedContent>(8)

    @Before fun setup() {
        MarkdownParseCache.clearForTest()
        DisplayRegexPartCache.clearForTest()
        context = ApplicationProvider.getApplicationContext()
    }

    @After fun tearDown() {
        compose.mainClock.autoAdvance = true
    }

    private fun pageOf(messages: List<ChatMessage>): PreparedChatContent = PreparedChatContent(
        messages = messages,
        versions = emptyMap(),
        bodies = messages.associate { it.id to PreparedMessage.plain(it, markdownEnabled = false, latexEnabled = false) },
        hasOlder = false,
        newerCount = 0,
    )

    private fun frame() {
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun mountSwitcher() {
        compose.setContent {
            MioTheme {
                Box(Modifier.fillMaxSize()) {
                    ChatSessionSwitcher(
                        uiState = uiState,
                        contentCache = contentCache,
                        preparedPages = preparedPages,
                        displayConfig = MessageDisplayConfig(userAvatar = false, markdownEnabled = false, latexEnabled = false),
                        savedScroll = null,
                        onRegenerate = {},
                        onSwipeVersion = { _, _ -> },
                        onDeleteMessage = {},
                        onEditMessage = { _, _ -> },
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
    fun draftFirstSendAdoptionNeverRendersDualSlotsOrOverlappingRetryCopyIcons() {
        val copyDesc = context.getString(com.mine.mio.core.contentui.R.string.chat_copy)
        val retryDesc = context.getString(R.string.chat_regenerate)
        val firstMsg = ChatMessage(
            id = "u-first-1",
            role = ChatRole.User,
            parts = listOf(ChatMessagePart.Text("你好，第一条消息")),
            createdAt = 1_000L,
        )

        // 0. 空新会话初始态（sessionId = null）
        preparedPages = mapOf("" to pageOf(emptyList()))
        uiState = ChatUiState(sessionId = null, messages = emptyList(), generating = false)
        mountSwitcher()
        compose.mainClock.autoAdvance = false

        // 1. 点击发送瞬间：beginSend(null) 乐观上屏 + generating=true + sentMessageId="u-first-1"
        val sentList = listOf(firstMsg)
        compose.runOnUiThread {
            contentCache[""] = CachedContent(sentList, emptyMap())
            preparedPages = mapOf("" to pageOf(sentList))
            uiState = ChatUiState(
                sessionId = null,
                messages = sentList,
                generating = true,
                awaitingFirstToken = true,
                sentMessageId = firstMsg.id,
            )
        }
        compose.waitForIdle()
        frame()
        compose.onAllNodesWithText("你好，第一条消息").assertCountEquals(1)
        compose.onAllNodesWithContentDescription(copyDesc).assertCountEquals(1)
        compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(0)

        // 2. 服务端回包 adoptSession(realSessionId = "s-adopted-1")：
        // 紧盯转正首帧及后续连续 6 帧，严禁出现双层气泡叠影或旧槽 active=false 泄露出的重试/双复制图标。
        compose.runOnUiThread {
            contentCache["s-adopted-1"] = CachedContent(sentList, emptyMap())
            preparedPages = mapOf(
                "" to pageOf(sentList),
                "s-adopted-1" to pageOf(sentList),
            )
            uiState = uiState.copy(sessionId = "s-adopted-1")
        }
        compose.waitForIdle()

        repeat(6) {
            frame()
            compose.onAllNodesWithText("你好，第一条消息").assertCountEquals(1)
            compose.onAllNodesWithContentDescription(copyDesc).assertCountEquals(1)
            compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(0)
        }
    }

    @Test
    fun switchingAwayFromGeneratingSessionFreezesExitingGenerationWithoutFlashingRetry() {
        val retryDesc = context.getString(R.string.chat_regenerate)
        val msg1 = ChatMessage("u-s1", ChatRole.User, listOf(ChatMessagePart.Text("会话一进行中")), createdAt = 1_000L)
        val msg2 = ChatMessage("u-s2", ChatRole.User, listOf(ChatMessagePart.Text("会话二进行中")), createdAt = 2_000L)

        contentCache["s1"] = CachedContent(listOf(msg1), emptyMap())
        contentCache["s2"] = CachedContent(listOf(msg2), emptyMap())
        preparedPages = mapOf(
            "s1" to pageOf(listOf(msg1)),
            "s2" to pageOf(listOf(msg2)),
        )
        uiState = ChatUiState(sessionId = "s1", messages = listOf(msg1), generating = true, awaitingFirstToken = true)
        mountSwitcher()
        compose.onAllNodesWithText("会话一进行中").assertCountEquals(1)
        compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(0)

        // 从生成中的 s1 切向同样在生成中的 s2：退场 85ms 内双槽并存期间，s1 旧槽必须冻结 generating=true，绝不闪出重试按钮。
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            uiState = ChatUiState(sessionId = "s2", messages = listOf(msg2), generating = true, awaitingFirstToken = true)
        }
        repeat(3) {
            frame()
            compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(0)
        }
        compose.onAllNodesWithText("会话一进行中").assertCountEquals(1)
        compose.onAllNodesWithText("会话二进行中").assertCountEquals(1)

        repeat(20) { frame() }
        compose.onAllNodesWithText("会话一进行中").assertCountEquals(0)
        compose.onAllNodesWithText("会话二进行中").assertCountEquals(1)
        compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(0)
    }

    @Test
    fun switchingFromEmptyDraftToExistingSessionDoesNotReuseDraftSlot() {
        val copyDesc = context.getString(com.mine.mio.core.contentui.R.string.chat_copy)
        val retryDesc = context.getString(R.string.chat_regenerate)
        val oldMsg = ChatMessage("u-old", ChatRole.User, listOf(ChatMessagePart.Text("历史会话旧消息")), createdAt = 500L)

        // 0. 空草稿新会话（sessionId = null, sentMessageId = null）
        preparedPages = mapOf("" to pageOf(emptyList()))
        uiState = ChatUiState(sessionId = null, messages = emptyList(), generating = false, sentMessageId = null)
        mountSwitcher()

        // 1. 抽屉切换到已有历史会话 s-old（sentMessageId 保持 null，非首发转正）
        compose.runOnUiThread {
            contentCache["s-old"] = CachedContent(listOf(oldMsg), emptyMap())
            preparedPages = mapOf(
                "" to pageOf(emptyList()),
                "s-old" to pageOf(listOf(oldMsg)),
            )
            uiState = ChatUiState(sessionId = "s-old", messages = listOf(oldMsg), generating = false, sentMessageId = null)
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("历史会话旧消息").assertCountEquals(1)
        compose.onAllNodesWithContentDescription(copyDesc).assertCountEquals(1)
        compose.onAllNodesWithContentDescription(retryDesc).assertCountEquals(1)
    }
}

package com.mine.mio.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.ChatRuntimeDeps
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LocalChatRuntimeDeps
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.parts.A2uiCardHost
import com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry
import com.mine.mio.feature.chat.message.parts.A2uiColdPreheater
import com.mine.mio.feature.chat.pipeline.CachedContent
import com.mine.mio.feature.chat.pipeline.ChatPresentationPipeline
import com.mine.mio.feature.chat.pipeline.FinalMarkdownCache
import com.mine.mio.feature.chat.pipeline.MarkdownDisplayInputs
import com.mine.mio.feature.chat.pipeline.PresentationRequest
import com.mine.mio.feature.chat.pipeline.hasUnpreparedSentImage
import com.mine.mio.feature.chat.pipeline.sentImageReferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// A2UI 卡片与 AI 回复图片冷启动首帧零跳动回归：
// 1. 结尾带已闭合 A2UI 卡片的会话冷启动：ChatPresentationPipeline 在放行首屏前完成 JSON 解析与宿主投喂，
//    上屏第 0 帧即渲染出完整 A2UI 卡片文案（零「正在加载」占位条闪烁，首帧高度与后续帧完全一致）；
// 2. AI 回复中的图片附件（非仅用户发图）同样纳入 .catalog 尺寸预热，不再按 4:3 占位后异步拉伸跳动。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class A2uiAndReplyImageColdStartLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test
    fun tailA2uiCardRendersFullHeightOnFirstVisibleFrameWithoutPlaceholderFlash() {
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val registry = A2uiCardHostRegistry()
        val bus = A2uiActionBus()
        val preheater = A2uiColdPreheater(appContext, registry, bus)
        val a2uiRaw = """
            <a2ui-json>
            [
              {"version":"v0.9","createSurface":{"surfaceId":"card-cold","catalogId":"https://a2ui.org/specification/v0_9/catalogs/basic/catalog.json"}},
              {"version":"v0.9","updateComponents":{"surfaceId":"card-cold","components":[
                {"id":"root","component":"Column","children":["title","body"]},
                {"id":"title","component":"Text","text":"冷启动首帧直出标题"},
                {"id":"body","component":"Text","text":"首帧完整正文内容，高度不得二次暴涨"}
              ]}}
            ]
            </a2ui-json>
        """.trimIndent()
        val tailMessage = ChatMessage(
            id = "asst-a2ui-tail",
            role = ChatRole.Assistant,
            parts = listOf(
                ChatMessagePart.Text("下面是交互卡片："),
                ChatMessagePart.A2ui(a2uiRaw),
            ),
        )

        val finalMarkdown = FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder("markdown")))
        val cache = LruMap<String, CachedContent>(2)
        var state by mutableStateOf(ChatUiState(sessionId = "cold-a2ui", coldSessionRestore = true, sessionLoading = true))
        val loadingText = appContext.getString(R.string.chat_a2ui_loading)

        compose.setContent {
            val scope = rememberCoroutineScope()
            val pipeline = remember(scope) {
                ChatPresentationPipeline(
                    scope = scope,
                    cache = finalMarkdown,
                    hasUnpreparedContent = preheater::needsPreheat,
                    preheatContent = preheater::preheat,
                )
            }
            val pages by pipeline.pages.collectAsState()
            val inputs = remember { MarkdownDisplayInputs(latex = true, skin = null, macro = null, markdown = true) }
            LaunchedEffect(state) {
                val sid = state.sessionId
                val cached = CachedContent(state.messages, state.versions, state.liveReplyId)
                cache[sid.orEmpty()] = cached
                pipeline.submit(
                    PresentationRequest(
                        sessionId = sid,
                        content = cached,
                        inputs = inputs,
                        saved = null,
                        generating = state.generating,
                        cold = state.coldSessionRestore,
                        loading = state.sessionLoading,
                        hasOlder = state.hasOlder,
                        newerCount = state.newerCount,
                    ),
                )
            }
            MioTheme {
                CompositionLocalProvider(
                    LocalChatRuntimeDeps provides ChatRuntimeDeps(
                        a2uiHostOf = { id -> registry.hostOf(id) { A2uiCardHost(appContext, bus) } },
                    ),
                ) {
                    ChatSessionSwitcher(
                        uiState = state,
                        contentCache = cache,
                        preparedPages = pages,
                        displayConfig = MessageDisplayConfig(markdownEnabled = true, avatarSurge = false),
                        savedScroll = null,
                        onRegenerate = {}, onSwipeVersion = { _, _ -> }, onDeleteMessage = {}, onEditMessage = { _, _ -> },
                        onLoadPage = {}, onWarmPages = {}, onJumpToLatest = {}, innerPadding = PaddingValues(0.dp),
                    )
                }
            }
        }

        compose.runOnIdle {
            state = state.copy(
                sessionLoading = false,
                messages = listOf(
                    ChatMessage("u1", ChatRole.User, listOf(ChatMessagePart.Text("给我画一张卡"))),
                    tailMessage,
                ),
            )
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("冷启动首帧直出标题", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        // 首帧已出现真卡，且绝不应退回「正在加载」占位条
        assertTrue(
            compose.onAllNodesWithText(loadingText, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
        )
        val firstBounds = compose.onAllNodesWithText("首帧完整正文内容，高度不得二次暴涨", useUnmergedTree = true)
            .fetchSemanticsNodes().single().boundsInRoot
        compose.waitForIdle()
        val settledBounds = compose.onAllNodesWithText("首帧完整正文内容，高度不得二次暴涨", useUnmergedTree = true)
            .fetchSemanticsNodes().single().boundsInRoot
        assertEquals("A2UI 卡片首帧与稳定帧位置高度不得跳变", firstBounds, settledBounds)
        assertNotNull(registry.peek(tailMessage.id)?.preparation(0)?.peek(a2uiRaw))
        assertFalse(preheater.needsPreheat(tailMessage))
        registry.clear()
    }

    @Test
    fun assistantReplyImageParticipatesInCatalogSizePreheat() {
        val assistantReply = ChatMessage(
            id = "asst-img",
            role = ChatRole.Assistant,
            parts = listOf(ChatMessagePart.Image("file:///storage/demo/portrait.png")),
        )
        assertTrue(assistantReply.hasUnpreparedSentImage(emptyMap()))
        val seen = mutableSetOf<String>()
        val refs = sentImageReferences(listOf(assistantReply), listOf(0), seen)
        assertEquals(setOf("file:///storage/demo/portrait.png"), refs)
        // 查完 .catalog 记入 lookedUpImageRefs 后不再阻塞尾消息展示
        assertFalse(assistantReply.hasUnpreparedSentImage(emptyMap(), lookedUp = refs))
    }
}

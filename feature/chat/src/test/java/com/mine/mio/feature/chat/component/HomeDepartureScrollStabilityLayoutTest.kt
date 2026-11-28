package com.mine.mio.feature.chat.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.mine.mio.core.contentui.render.FinalMarkdownDiskStore
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.LruMap
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.SavedScroll
import com.mine.mio.feature.chat.message.SavedScrollStore
import com.mine.mio.feature.chat.message.parts.richtext.FinalMarkdownCache
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentPreheat
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// 回归验证：非冷启会话从 Home 返回后继续滚至底部，再次双击胶囊进 Home（LocalNavForeground 翻 false、
// returning 变 null、restoreCold 翻 false）时，底层仍可见的 MessageList 绝不得切换 LazyListState 分支导致列表瞬移回旧位。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w393dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeDepartureScrollStabilityLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test
    fun leavingToHomeAgainAfterReturningAndScrollingToBottomNeverTeleportsList() {
        val context: Context = ApplicationProvider.getApplicationContext()
        startKoin {
            androidContext(context)
            modules(
                repositoryModule,
                module {
                    single { FinalMarkdownCache(FinalMarkdownDiskStore(files.newFolder())) }
                    single { RichContentPreheat(get<SettingsRepository>(), RichContentHost(context)) }
                },
            )
        }
        try {
            val session = "session-roundtrip"
            val messages = (0 until 32).map { index ->
                ChatMessage(
                    id = "m-$index",
                    role = if (index % 2 == 0) ChatRole.User else ChatRole.Assistant,
                    parts = listOf(ChatMessagePart.Text("消息内容 #$index · " + "占位段落内容。".repeat(8))),
                )
            }
            val homeWindow = HomeChatWindow()
            var anchor: SavedScroll? = SavedScroll("m-6", 0)
            val scrollStore = object : SavedScrollStore {
                override fun get(sessionId: String): SavedScroll? = anchor
                override fun set(sessionId: String, value: SavedScroll) { anchor = value }
                override fun remove(sessionId: String) { anchor = null }
            }
            val owner = object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
            owner.lifecycle.currentState = Lifecycle.State.RESUMED

            var mounted by mutableStateOf(true)
            var foreground by mutableStateOf(true)
            val uiState = ChatUiState(
                sessionId = session,
                coldSessionRestore = false,
                messages = messages,
            )

            compose.setContent {
                MioTheme {
                    val holder = rememberSaveableStateHolder()
                    Box(Modifier.fillMaxSize()) {
                        if (mounted) {
                            CompositionLocalProvider(
                                LocalLifecycleOwner provides owner,
                                LocalNavForeground provides foreground,
                            ) {
                                // 复现 ChatScreen.kt 语义：returning 绑定 foreground，离场翻 false 时立即归 null。
                                val returning = remember(homeWindow, session, foreground) {
                                    if (foreground) homeWindow.departure else null
                                }
                                holder.SaveableStateProvider(session) {
                                    ChatSessionSwitcher(
                                        uiState = uiState,
                                        contentCache = remember { LruMap(4) },
                                        displayConfig = MessageDisplayConfig(avatarSurge = false),
                                        skin = null,
                                        skinReady = true,
                                        macroEvaluator = null,
                                        savedScroll = scrollStore,
                                        onRegenerate = {},
                                        onSwipeVersion = { _, _ -> },
                                        onDeleteMessage = {},
                                        onEditMessage = { _, _ -> },
                                        onLoadPage = {},
                                        onWarmPages = {},
                                        onJumpToLatest = {},
                                        innerPadding = PaddingValues(0.dp),
                                        homeWindow = homeWindow,
                                        returning = returning,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. 首次挂载落在旧锚点 m-6（此时 restoreCold == false，SaveableStateHolder 记录旧位 m-6）
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("消息内容 #6", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            // 2. 第一次进入 Home 并卸载聊天页
            compose.runOnIdle {
                homeWindow.leave(session)
                foreground = false
            }
            compose.waitForIdle()
            compose.runOnIdle { mounted = false }
            compose.waitForIdle()

            // 3. 从 Home 返回聊天页（此时 returning != null，restoreCold == true）
            compose.runOnIdle {
                homeWindow.captureReturnSource(messages)
                foreground = true
                mounted = true
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("消息内容 #6", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            // 4. 用户回到底部 m-31（距 m-6 超过数屏）
            val jumpLabel = context.getString(R.string.chat_scroll_to_bottom)
            compose.onNodeWithContentDescription(jumpLabel).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("消息内容 #31", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            // 5. 第二次双击胶囊进 Home：LocalNavForeground 翻 false，Chat 仍在转场背景可见（mounted = true）
            compose.runOnIdle {
                homeWindow.leave(session)
                foreground = false
            }
            compose.waitForIdle()

            // 关键断言：进 Home 转场首帧背景列表仍停在最底部 m-31，绝不瞬移回 m-6！
            assertTrue(
                "Background list teleported away from bottom message m-31 when leaving to Home!",
                compose.onAllNodesWithText("消息内容 #31", substring = true).fetchSemanticsNodes().isNotEmpty(),
            )
            assertTrue(
                "Background list jumped back to stale anchor m-6 when leaving to Home!",
                compose.onAllNodesWithText("消息内容 #6", substring = true).fetchSemanticsNodes().isEmpty(),
            )

            // 6. 卸载后再从 Home 返回，依然精确恢复在底部 m-31
            compose.runOnIdle { mounted = false }
            compose.waitForIdle()
            compose.runOnIdle {
                homeWindow.captureReturnSource(messages)
                foreground = true
                mounted = true
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("消息内容 #31", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            assertTrue(
                "Expected bottom message m-31 after second Home return",
                compose.onAllNodesWithText("消息内容 #31", substring = true).fetchSemanticsNodes().isNotEmpty(),
            )
        } finally {
            stopKoin()
        }
    }
}

package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.contentui.cache.FinalMarkdownDiskStore
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.FontSettings
import com.mine.mio.core.model.ThinkingConfig
import com.mine.mio.feature.chat.ChatScreenShellState
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.viewstate.SavedScroll
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

// Rust 冷启骨架屏死锁回归测试：
// 模拟 primeLoopbackServer → shellState 就绪（skinReady=true）→ BackendRouter.onBackendSwitched 触发
// scaffoldCaches.clear()（即 presentationPipeline.clear()），且清场前后 uiState/shellState 仍为相同空新聊天态；
// 验证 bindPresentationPipeline 监听 clearRevision 后必立即重投当前页，preparedPages[""] 不得永久为空。
@OptIn(ExperimentalCoroutinesApi::class)
class PresentationPipelineBindingTest {

    @Test
    fun clearingPipelineRepublishesCurrentSessionEvenWhenUiAndShellStatesAreUnchanged() = runTest(UnconfinedTestDispatcher()) {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val tempDir = File(System.getProperty("java.io.tmpdir"), "mio-pipeline-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val cache = FinalMarkdownCache(FinalMarkdownDiskStore(tempDir))
            val pipeline = ChatPresentationPipeline(scope = backgroundScope, cache = cache)
            val scaffoldCaches = ChatScaffoldCaches(onClear = pipeline::clear)
            val savedScrolls = object : SavedScrollStore {
                override fun get(sessionId: String): SavedScroll? = null
                override fun set(sessionId: String, value: SavedScroll) = Unit
                override fun remove(sessionId: String) = Unit
            }
            val uiState = MutableStateFlow(ChatUiState(sessionId = null, sessionLoading = false))
            val shellState = MutableStateFlow(sampleShellState(tempDir, skinReady = false))

            bindPresentationPipeline(
                scope = backgroundScope,
                pipeline = pipeline,
                finalMarkdown = cache,
                scaffoldCaches = scaffoldCaches,
                savedScrolls = savedScrolls,
                uiState = uiState,
                shellState = shellState,
                macroEvaluator = DisplayMacroEvaluator(),
                dispatcher = dispatcher,
            )
            assertNull(pipeline.pages.value[""], "skinReady=false 时应暂缓发布")

            // 第一步：Rust 内核就绪，activeClient 热切，shellState 变为 skinReady=true
            shellState.value = sampleShellState(tempDir, skinReady = true)
            assertNotNull(pipeline.pages.value[""], "skinReady=true 后应已产出空新聊天成品页")

            // 第二步：onBackendSwitched 触发 resetForBackendSwitch -> scaffoldCaches.clear()，
            // 清场前后 uiState 与 shellState 结构完全相等（均保持新聊天空态，StateFlow 不会重发）
            scaffoldCaches.clear()
            assertNotNull(
                pipeline.pages.value[""],
                "清场后即便 uiState/shellState 未变化也必须由 clearRevision 重投当前页，绝不卡死骨架屏",
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun sampleShellState(dir: File, skinReady: Boolean): ChatScreenShellState {
        val skinStore = DisplaySkinSnapshotStore(dir)
        return ChatScreenShellState(
            chatModels = emptyList(),
            currentModelId = "",
            modelName = "",
            thinking = ThinkingConfig(),
            assistants = emptyList(),
            currentAssistant = null,
            currentAssistantId = "",
            effectSettings = EffectSettings(),
            fontSettings = FontSettings(),
            displayConfigBase = MessageDisplayConfig(markdownEnabled = true),
            displaySkin = displaySkinHandle(emptyList(), skinStore.newChatSessionKey(), skinStore),
            skinReady = skinReady,
            ringWindow = 0,
            configOwner = SessionConfigOwner(null, ""),
            userName = "",
            persona = "",
        )
    }
}

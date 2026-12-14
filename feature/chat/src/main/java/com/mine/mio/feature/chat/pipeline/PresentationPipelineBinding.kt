package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.feature.chat.ChatScreenShellState
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 纯 Kotlin 协程驱动桥：订阅 `uiState + shellState` 主动刷新 `contentCache`、`FinalMarkdownCache.show/hide`
 * 与 `ChatPresentationPipeline.submit(...)`；彻底告别 `@Composable` 组合期同步拿锁 `submit()` 引发的二次重组。
 */
internal fun bindPresentationPipeline(
    scope: CoroutineScope,
    pipeline: ChatPresentationPipeline,
    finalMarkdown: FinalMarkdownCache,
    scaffoldCaches: ChatScaffoldCaches,
    savedScrolls: SavedScrollStore,
    uiState: StateFlow<ChatUiState>,
    shellState: StateFlow<ChatScreenShellState>,
    macroEvaluator: DisplayMacroEvaluator,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
) {
    var shownSessionId: String? = null
    var shownInputs: MarkdownDisplayInputs? = null

    fun syncShown(sessionId: String?, inputs: MarkdownDisplayInputs, markdownEnabled: Boolean) {
        val nextSid = if (markdownEnabled) sessionId else null
        val nextInputs = if (nextSid != null) inputs else null
        if (nextSid == shownSessionId && nextInputs == shownInputs) return
        val prevSid = shownSessionId
        val prevInputs = shownInputs
        if (prevSid != null && prevInputs != null) finalMarkdown.hide(prevSid, prevInputs)
        shownSessionId = nextSid
        shownInputs = nextInputs
        if (nextSid != null && nextInputs != null) finalMarkdown.show(nextSid, nextInputs)
    }

    fun submitSnapshot(ui: ChatUiState, shell: ChatScreenShellState) {
        val sid = ui.sessionId
        val key = sid.orEmpty()
        val prev = scaffoldCaches.contentCache[key]
        val content = if (
            prev != null &&
            prev.messages === ui.messages &&
            prev.versions === ui.versions &&
            prev.liveReplyId == ui.liveReplyId
        ) {
            prev
        } else {
            CachedContent(ui.messages, ui.versions, ui.liveReplyId).also {
                scaffoldCaches.contentCache[key] = it
            }
        }
        val inputs = MarkdownDisplayInputs(
            latex = shell.displayConfigBase.latexEnabled,
            skin = shell.displaySkin,
            macro = macroEvaluator,
            markdown = shell.displayConfigBase.markdownEnabled,
        )
        syncShown(sid, inputs, shell.displayConfigBase.markdownEnabled)
        pipeline.submit(
            PresentationRequest(
                sessionId = sid,
                content = content,
                inputs = inputs,
                saved = sid?.let(savedScrolls::get),
                generating = ui.generating,
                cold = ui.coldSessionRestore,
                loading = ui.sessionLoading || !shell.skinReady,
                hasOlder = ui.hasOlder,
                newerCount = ui.newerCount,
            ),
        )
    }

    // 首帧同步预填，确保冷启动与切页重入第 0 帧即命中 preparedPages，零空白闪烁。
    submitSnapshot(uiState.value, shellState.value)

    scope.launch(dispatcher) {
        try {
            // 同步监听 pipeline.clearRevision：Rust 回环就绪/切节点清场后即便 uiState 与 shellState 结构相等，也必重投当前页防骨架永驻。
            combine(uiState, shellState, pipeline.clearRevision) { ui, shell, _ -> ui to shell }
                .collect { (ui, shell) -> submitSnapshot(ui, shell) }
        } finally {
            val prevSid = shownSessionId
            val prevInputs = shownInputs
            shownSessionId = null
            shownInputs = null
            if (prevSid != null && prevInputs != null) finalMarkdown.hide(prevSid, prevInputs)
        }
    }
}

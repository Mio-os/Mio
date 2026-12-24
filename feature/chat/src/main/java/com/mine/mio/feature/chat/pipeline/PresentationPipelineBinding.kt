package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.feature.chat.ChatScreenShellState
import com.mine.mio.feature.chat.ChatUiState
import com.mine.mio.feature.chat.viewstate.SavedScrollStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 仅投影影响展示加工管道的字段（剥离 `draft` / `attachments` / 指示器等高频输入态），
 * 彻底杜绝每次敲字都在主线程唤醒 `submitSnapshot` 与 `pipeline.submit`。
 */
private class PresentationUiSlice(
    val sessionId: String?,
    val messages: List<ChatMessage>,
    val versions: Map<String, List<String>>,
    val liveReplyId: String?,
    val generating: Boolean,
    val coldSessionRestore: Boolean,
    val sessionLoading: Boolean,
    val hasOlder: Boolean,
    val newerCount: Int,
) {
    override fun equals(other: Any?): Boolean =
        other is PresentationUiSlice &&
            sessionId == other.sessionId &&
            messages === other.messages &&
            versions === other.versions &&
            liveReplyId == other.liveReplyId &&
            generating == other.generating &&
            coldSessionRestore == other.coldSessionRestore &&
            sessionLoading == other.sessionLoading &&
            hasOlder == other.hasOlder &&
            newerCount == other.newerCount

    override fun hashCode(): Int =
        (sessionId?.hashCode() ?: 0) * 31 + System.identityHashCode(messages)
}

private fun ChatUiState.toPresentationSlice(): PresentationUiSlice = PresentationUiSlice(
    sessionId = sessionId,
    messages = messages,
    versions = versions,
    liveReplyId = liveReplyId,
    generating = generating,
    coldSessionRestore = coldSessionRestore,
    sessionLoading = sessionLoading,
    hasOlder = hasOlder,
    newerCount = newerCount,
)

private data class PresentationShellSlice(
    val latexEnabled: Boolean,
    val markdownEnabled: Boolean,
    val displaySkin: DisplaySkinHandle,
    val skinReady: Boolean,
)

private fun ChatScreenShellState.toPresentationShellSlice(): PresentationShellSlice = PresentationShellSlice(
    latexEnabled = displayConfigBase.latexEnabled,
    markdownEnabled = displayConfigBase.markdownEnabled,
    displaySkin = displaySkin,
    skinReady = skinReady,
)

/**
 * 纯 Kotlin 协程驱动桥：订阅 `uiState（剥离草稿/附件）+ shellState（仅投影渲染相关 4 字段）`，
 * 直接驱动 `FinalMarkdownCache.show/hide` 与 `ChatPresentationPipeline.submit(...)`（零重复中间 LRU 副本）。
 */
internal fun bindPresentationPipeline(
    scope: CoroutineScope,
    pipeline: ChatPresentationPipeline,
    finalMarkdown: FinalMarkdownCache,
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

    fun submitSnapshot(ui: PresentationUiSlice, shell: PresentationShellSlice) {
        val sid = ui.sessionId
        val content = CachedContent(ui.messages, ui.versions, ui.liveReplyId)
        val inputs = MarkdownDisplayInputs(
            latex = shell.latexEnabled,
            skin = shell.displaySkin,
            macro = macroEvaluator,
            markdown = shell.markdownEnabled,
        )
        syncShown(sid, inputs, shell.markdownEnabled)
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
    submitSnapshot(uiState.value.toPresentationSlice(), shellState.value.toPresentationShellSlice())

    scope.launch(dispatcher) {
        try {
            val relevantUi = uiState.map(ChatUiState::toPresentationSlice).distinctUntilChanged()
            val relevantShell = shellState.map(ChatScreenShellState::toPresentationShellSlice).distinctUntilChanged()
            // 同步监听 pipeline.clearRevision：Rust 回环就绪/切节点清场后即便 uiState 与 shellState 结构相等，也必重投当前页防骨架永驻。
            combine(relevantUi, relevantShell, pipeline.clearRevision) { ui, shell, _ -> ui to shell }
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

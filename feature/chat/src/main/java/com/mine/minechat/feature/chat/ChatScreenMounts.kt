package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.tool.runRoot

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.AppSnackbarState
import com.mine.minechat.core.designsystem.component.AppSnackbarType
import com.mine.minechat.core.editor.source.LocalEditorSessions
import com.mine.minechat.feature.chat.component.LocalFlowRuns
import com.mine.minechat.feature.chat.component.LocalFlowTranscriptDisplay
import com.mine.minechat.feature.chat.component.rememberSessionFlowRuns
import com.mine.minechat.feature.chat.message.MessageDisplayConfig
import com.mine.minechat.feature.chat.message.MessageTextEditorSource
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichStreamingMessageId
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentActivationLayer
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.minechat.feature.chat.voice.LocalTtsPlayback
import org.koin.compose.koinInject

@Composable
internal fun ChatScreenMounts(
    uiState: ChatUiState,
    viewModel: ChatViewModel,
    displayConfig: MessageDisplayConfig,
    snackbarState: AppSnackbarState,
    content: @Composable () -> Unit,
) {
    // ===== 富内容宿主穿线：协调器 + 激活器两个 Local 盖住整棵会话树（不捅穿五层参数链） =====
    val richHost: RichContentHost = koinInject()
    val richColorScheme = MaterialTheme.colorScheme
    val richDark = isSystemInDarkTheme()
    LaunchedEffect(richColorScheme, richDark) { richHost.updateTheme(richDark, richColorScheme) }
    // 首渲成型信号：生成中的末尾消息 id——流式期富内容卡挂起首渲，Done 后一次性渲完整块。
    val richStreamingMessageId = if (uiState.generating) uiState.messages.lastOrNull()?.id else null
    // 消息朗读错误 → 全局提示条（一次性，消费后清空）——与语音输入同一通道
    val ttsState by viewModel.ttsPlayback.state.collectAsStateWithLifecycle()
    LaunchedEffect(ttsState.error) {
        ttsState.error?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.ttsPlayback.clearError()
        }
    }
    val flowRuns = rememberSessionFlowRuns(uiState.sessionId)
    CompositionLocalProvider(
        LocalFlowRuns provides flowRuns,
        LocalFlowTranscriptDisplay provides displayConfig,
        LocalRichContentCoordinator provides richHost.coordinator,
        LocalRichContentActivator provides richHost::requestActivation,
        LocalRichStreamingMessageId provides richStreamingMessageId,
        LocalTtsPlayback provides viewModel.ttsPlayback,
    ) {
        content()
    }

    // 模型提问卡（#72 M4）：QuestionBus pending 队首弹窗，作答回落 bus resolve
    val questionSession by viewModel.uiState.collectAsStateWithLifecycle()
    AskUserMount(questionSession.sessionId)

    // A2UI 卡片交互挂载点（M2）：总线 action → 程序化一轮（EXTERNAL；生成中内核排队）
    A2uiActionMount(onSubmit = viewModel::onA2uiAction)

    // 富内容激活层：全局唯一活 WebView 全屏覆盖，挂根处随激活态显隐
    RichContentActivationLayer(host = richHost)
}

// 模型提问按当前真实根会话投影，作答核对根与问题 ID。
// 不许 dismiss（挂起的工具在等）；取消传播由总线 finally 撤卡（用户点停止 = 问题作废）。
@Composable
private fun AskUserMount(sessionId: String?, bus: com.mine.minechat.core.domain.tool.QuestionBus = koinInject()) {
    val sessions: com.mine.minechat.core.domain.repository.SessionRepository = koinInject()
    val resolved by androidx.compose.runtime.produceState<Pair<String?, String?>>(null to null, sessionId) {
        value = sessionId to sessionId?.let { sid -> sessions.getById(sid)?.let { row ->
            row.parentSessionId?.let { sessions.runRoot(it) } ?: row.id
        } }
    }
    val owner = resolved.second.takeIf { resolved.first == sessionId }
    val pending by bus.pending.collectAsStateWithLifecycle()
    pending.firstOrNull { it.rootSessionId == owner }?.let { question ->
        com.mine.minechat.feature.chat.component.AskUserDialog(
            question = question,
            onAnswer = { answer -> bus.answer(question.rootSessionId, question.id, answer) },
        )
    }
}

// A2UI 卡片交互挂载点（M2）：collect A2uiActionBus（进程级单例，A2uiCardHost 拦截器在点击现场投递），
// action → 用户消息文本 → viewModel 程序化提交。总线在聊天页可见期才收听——点击只发生在屏上，零丢失窗口。
@Composable
private fun A2uiActionMount(bus: A2uiActionBus = koinInject(), onSubmit: (String) -> Unit) {
    LaunchedEffect(bus) {
        bus.actions.collect { action -> onSubmit(action.toUserText()) }
    }
}


@Composable
internal fun chatMessageEditor(
    viewModel: ChatViewModel,
    onPushTextEditorRoute: ((String) -> Unit)?,
): ((String, String) -> Unit)? {
    val editorSessions = LocalEditorSessions.current ?: return null
    val openEditor = onPushTextEditorRoute ?: return null
    return { messageId, initialText ->
        val sessionId = "message:$messageId"
        val source = MessageTextEditorSource(
            initialText = initialText,
            onCommit = { text -> viewModel.onEditMessage(messageId, text) },
            title = null,
        )
        editorSessions.register(sessionId = sessionId, source = source)
        openEditor(sessionId)
    }
}

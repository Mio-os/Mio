package com.mine.mio.feature.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.rememberSelectedTextFonts
import com.mine.mio.core.editor.source.LocalEditorSessions
import com.mine.mio.core.model.FontSettings
import com.mine.mio.feature.chat.component.LocalFlowRuns
import com.mine.mio.feature.chat.component.LocalFlowTranscriptDisplay
import com.mine.mio.feature.chat.component.rememberSessionFlowRuns
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.MessageTextEditorSource
import com.mine.mio.core.contentui.render.LocalBodyFonts
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichStreamingMessageId
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentActivationLayer
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import kotlinx.coroutines.flow.Flow
import org.koin.compose.koinInject

@Composable
internal fun ChatScreenMounts(
    uiState: ChatUiState,
    viewModel: ChatViewModel,
    displayConfig: MessageDisplayConfig,
    snackbarState: AppSnackbarState,
    fontSettings: Flow<FontSettings>,
    fontSettingsSnapshot: () -> FontSettings = { FontSettings() },
    keepScreenOn: Boolean = false,
    content: @Composable () -> Unit,
) {
    KeepScreenOnEffect(keepScreenOn)
    // ===== 富内容宿主穿线：协调器 + 激活器两个 Local 盖住整棵会话树（不捅穿五层参数链） =====
    val richHost: RichContentHost = koinInject()
    val richColorScheme = MaterialTheme.colorScheme
    val richDark = LocalDarkMode.current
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
    val fonts by fontSettings.collectAsStateWithLifecycle(initialValue = remember { fontSettingsSnapshot() })
    CompositionLocalProvider(
        LocalBodyFonts provides rememberSelectedTextFonts(fonts),
        LocalFlowRuns provides flowRuns,
        LocalFlowTranscriptDisplay provides displayConfig,
        LocalRichContentCoordinator provides richHost.coordinator,
        LocalRichContentActivator provides richHost::requestActivation,
        LocalRichStreamingMessageId provides richStreamingMessageId,
        LocalTtsPlayback provides viewModel.ttsPlayback,
    ) {
        content()
    }

    // A2UI 卡片交互挂载点（M2）：总线 action → 程序化一轮（EXTERNAL；生成中内核排队）
    A2uiActionMount(onSubmit = viewModel::onA2uiAction)

    // 富内容激活层：全局唯一活 WebView 全屏覆盖，挂根处随激活态显隐
    RichContentActivationLayer(host = richHost)
}

// 单一入口持有亮屏标记（流式生成 || 语音录音合并判定），避免双挂时先结束的一方清掉另一方的常亮。
@Composable
private fun KeepScreenOnEffect(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        if (enabled) view.keepScreenOn = true
        onDispose {
            if (enabled) view.keepScreenOn = false
        }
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
    return remember(editorSessions, openEditor, viewModel) {
        { messageId, initialText ->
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
}

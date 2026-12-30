package com.mine.mio.feature.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.AppSnackbarState
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.theme.LocalBodyFonts
import com.mine.mio.core.designsystem.theme.LocalDarkMode
import com.mine.mio.core.designsystem.theme.rememberStylePackBodyFonts
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.editor.source.LocalEditorSessions
import com.mine.mio.core.model.FontSettings
import com.mine.mio.feature.chat.message.MessageTextEditorSource
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentActivationLayer
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentHost
import com.mine.mio.feature.chat.voice.LocalTtsPlayback
import org.koin.compose.koinInject

@Composable
internal fun ChatScreenMounts(
    viewModel: ChatViewModel,
    snackbarState: AppSnackbarState,
    fontSettings: FontSettings,
    keepScreenOn: Boolean = false,
    content: @Composable () -> Unit,
) {
    KeepScreenOnEffect(keepScreenOn)
    // ===== 富内容宿主穿线：协调器 + 激活器两个 Local 盖住整棵会话树（不捅穿五层参数链） =====
    val richHost: RichContentHost = koinInject()
    val a2uiActionBus: A2uiActionBus = koinInject()
    val a2uiRegistry: com.mine.mio.feature.chat.message.parts.A2uiCardHostRegistry = koinInject()
    val appContext = LocalContext.current.applicationContext
    val runtimeDeps = remember(viewModel, a2uiActionBus, a2uiRegistry, appContext) {
        ChatRuntimeDeps(
            media = viewModel.mediaRepo,
            nodeFiles = viewModel.nodeFiles,
            a2uiHostOf = { messageId ->
                a2uiRegistry.hostOf(messageId) {
                    com.mine.mio.feature.chat.message.parts.A2uiCardHost(appContext, a2uiActionBus)
                }
            },
        )
    }
    val richColorScheme = MaterialTheme.styleColors.colorScheme
    val richDark = LocalDarkMode.current
    val styleKit = LocalMioStyleKit.current
    val richSharp = styleKit.shapes.isSharpGeometry
    val richFontCss = styleKit.tokens.typography.cssFontFamily()
    val richCodeFontCss = styleKit.tokens.typography.cssCodeFontFamily()
    val richBorderWidthDp = styleKit.borders.hairline.value
    LaunchedEffect(richColorScheme, richDark, richSharp, richFontCss, richCodeFontCss, richBorderWidthDp) {
        richHost.updateTheme(
            dark = richDark,
            colorScheme = richColorScheme,
            sharpGeometry = richSharp,
            fontFamilyCss = richFontCss,
            codeFontFamilyCss = richCodeFontCss,
            borderWidthDp = richBorderWidthDp,
        )
    }
    // 消息朗读错误 → 全局提示条（一次性，消费后清空）——与语音输入同一通道
    val ttsState by viewModel.ttsPlayback.state.collectAsStateWithLifecycle()
    LaunchedEffect(ttsState.error) {
        ttsState.error?.let {
            snackbarState.show(it, AppSnackbarType.Error)
            viewModel.ttsPlayback.clearError()
        }
    }
    val packFontFamily = LocalMioStyleKit.current.tokens.typography.fontFamily
    val bodyFonts = rememberStylePackBodyFonts(packFontFamily, fontSettings)
    CompositionLocalProvider(
        LocalBodyFonts provides bodyFonts,
        LocalRichContentActivator provides richHost::requestActivation,
        LocalTtsPlayback provides viewModel.ttsPlayback,
        LocalChatRuntimeDeps provides runtimeDeps,
    ) {
        content()
    }

    // 仅前台聊天页收听进程级单例 A2UI 总线与富内容激活层，杜绝主聊天页与子代理聊天页双触发/抢 WebView
    if (LocalNavForeground.current) {
        A2uiActionMount(bus = a2uiActionBus, onSubmit = viewModel::onA2uiAction)
        RichContentActivationLayer(host = richHost)
    }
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
private fun A2uiActionMount(bus: A2uiActionBus, onSubmit: (String) -> Unit) {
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

package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceActions
import com.mine.minechat.feature.voice.component.VoiceContent
import com.mine.minechat.feature.voice.component.VoiceFormatPicker
import com.mine.minechat.feature.voice.component.VoiceProviderPicker
import com.mine.minechat.feature.voice.component.VoiceTarget
import org.koin.androidx.compose.koinViewModel

/** 当前打开的弹层（同一时刻只有一个）。 */
private sealed interface VoiceSheet {
    data class Provider(val target: VoiceTarget) : VoiceSheet
    data object Format : VoiceSheet
}

/**
 * 语音服务页（入口：设置 › 功能配置 › 语音）。
 *
 * 只做三件事：注入 VM、托管弹层开启态、把写口转成 [VoiceActions]。
 * 真正的 UI 在 [VoiceContent]（无状态）。
 */
@Composable
fun VoiceScreen(
    onBack: () -> Unit = {},
    viewModel: VoiceViewModel = koinViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<VoiceSheet?>(null) }

    val actions = remember(viewModel) {
        VoiceActions(
            openProvider = { sheet = VoiceSheet.Provider(it) },
            openFormat = { sheet = VoiceSheet.Format },
            onTtsModelChange = viewModel::onTtsModelChange,
            onTtsVoiceChange = viewModel::onTtsVoiceChange,
            // 输入框给的是字符串：非数字时**不改**（传当前值），不要传 0——
            // 0 会被存储层夹成下限 200，表现为「清空后自己跳成 200」，比不改更迷惑。
            onTtsMaxCharsChange = { raw ->
                raw.toIntOrNull()?.let(viewModel::onTtsMaxCharsChange)
            },
            onAsrModelChange = viewModel::onAsrModelChange,
        )
    }

    VoiceContent(state = state, onBack = onBack, actions = actions)

    when (val current = sheet) {
        is VoiceSheet.Provider -> {
            val isTts = current.target == VoiceTarget.Tts
            VoiceProviderPicker(
                title = "选择提供商",
                providers = state.voiceProviders.map { it.id to it.name },
                selectedId = if (isTts) state.settings.ttsProviderId else state.settings.asrProviderId,
                onSelect = { id ->
                    if (isTts) viewModel.onTtsProviderSelect(id) else viewModel.onAsrProviderSelect(id)
                    sheet = null
                },
                onDismiss = { sheet = null },
            )
        }

        is VoiceSheet.Format -> VoiceFormatPicker(
            current = state.settings.ttsFormat,
            onSelect = { format ->
                viewModel.onTtsFormatSelect(format)
                sheet = null
            },
            onDismiss = { sheet = null },
        )

        null -> Unit
    }
}

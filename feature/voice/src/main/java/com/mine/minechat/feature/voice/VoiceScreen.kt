package com.mine.minechat.feature.voice

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.feature.voice.component.VoiceContent
import org.koin.androidx.compose.koinViewModel

/**
 * 语音服务页（入口：设置 › 功能配置 › 语音）。
 *
 * 只做三件事：注入 VM、收集状态、转交无状态内容件。
 * 页面语义 = 云端语音服务的接入配置面（TTS 出声 / ASR 出字）；本地 ASR 模型接入后
 * 仍在同一页里选「服务来源」，不另开页面。
 */
@Composable
fun VoiceScreen(
    onBack: () -> Unit = {},
    viewModel: VoiceViewModel = koinViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    VoiceContent(state = uiState, onBack = onBack)
}

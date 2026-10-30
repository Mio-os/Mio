package com.mine.minechat.feature.voice

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 语音服务页 ViewModel。
 *
 * M1 只承载页面状态与「已接入」派生判据；端点读写随接口层（TTS / ASR 两个 repository）
 * 一并接入，届时本 VM 改为从设置仓库取流，页面与路由零改动。
 */
class VoiceViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(VoiceUiState())
    val uiState: StateFlow<VoiceUiState> = _uiState.asStateFlow()
}

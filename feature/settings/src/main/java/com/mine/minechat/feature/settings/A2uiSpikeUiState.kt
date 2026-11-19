package com.mine.minechat.feature.settings

/** A2UI 试点页状态：出站事件回显 + 流式播放中标记（防重入） */
data class A2uiSpikeUiState(
    val events: List<String> = emptyList(),
    val streaming: Boolean = false,
)

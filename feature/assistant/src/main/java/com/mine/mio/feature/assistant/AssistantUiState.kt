package com.mine.mio.feature.assistant

// 助手列表项（已解析绑定模型名）；isDefault 为内置默认助手：只能复制、不可删除。
data class AssistantListItem(
    val id: String,
    val name: String,
    val avatar: String,
    val modelName: String,
    val isDefault: Boolean = false,
)

data class AssistantUiState(
    val assistants: List<AssistantListItem> = emptyList(),
    val loaded: Boolean = true,
)
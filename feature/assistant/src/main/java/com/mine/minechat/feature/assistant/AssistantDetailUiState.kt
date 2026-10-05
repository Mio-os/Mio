package com.mine.minechat.feature.assistant

import com.mine.minechat.core.model.Assistant

/** 助手详情中枢页状态。[id] 为空 = 尚未落库（新建加载中）；[assistant] 是当前助手的实时镜像（编辑来自子页即时回写）。 */
data class AssistantDetailUiState(
    val id: String? = null,
    val assistant: Assistant? = null,
) {
    val name: String get() = assistant?.name.orEmpty()
    val avatar: String get() = assistant?.avatar.orEmpty()
}
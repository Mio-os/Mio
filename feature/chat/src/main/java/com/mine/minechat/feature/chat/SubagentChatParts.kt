package com.mine.minechat.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.minechat.core.designsystem.component.ModelSelectSheet
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.chatSelectable

/** 子代理会话页模型选择（子代理 = 普通会话：模型写会话行，生成服务下一轮生效）。 */
@Composable
internal fun SubagentModelPicker(
    show: Boolean,
    models: List<ModelInfo>,
    currentModelId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!show) return
    ModelSelectSheet(
        models = remember(models) { models.chatSelectable() },
        currentModelId = currentModelId.orEmpty(),
        onSelect = onSelect,
        onDismiss = onDismiss,
    )
}

/** 顶栏 meta：模型 · 状态 · token · 会话 id 短显示（完整 UUID 在库/事件；用量取自终稿 assistant 消息）。 */
internal fun subagentMeta(
    modelName: String,
    running: Boolean,
    lastReply: ChatMessage?,
    subagentId: String,
): String {
    val state = when {
        running -> "运行中…"
        lastReply != null -> "完成"
        else -> "无回复"
    }
    val usage = lastReply?.usage
    val tok = usage?.let { " · ${it.promptTokens + it.completionTokens} tok" } ?: ""
    return "模型 ${modelName.ifBlank { "默认" }} · $state$tok · ${subagentId.take(8)}"
}
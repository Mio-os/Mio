package com.mine.minechat.core.designsystem.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 删除确认弹窗（全项目唯一标准）：标题 + 警示文案 + error 红「删除」/ 默认色「取消」。
 * 文案全参数化（title/message 由调用方 feature 的 strings 提供，实体差异不进组件），零业务逻辑。
 * 两次法则：助手/提供商/预设/世界书/正则组/知识库六份同构私有副本 → 上提归一（2026-09-17）。
 *
 * 骨架委托 [ConfirmDialog]（2026-09-29）：两者只差「确认键的字与色」，实现同一份。
 * **非破坏性**的确认（如「取消选择」）用 [ConfirmDialog] 本体，别借本件——红「删除」会读成要删数据。
 */
@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    ConfirmDialog(
        title = title,
        message = message,
        confirmLabel = stringResource(R.string.common_delete),
        onDismiss = onDismiss,
        onConfirm = onConfirm,
        confirmColor = MaterialTheme.colorScheme.error,
    )
}

@Preview(showBackground = true)
@Composable
private fun ConfirmDeleteDialogPreview() {
    MineChatTheme {
        ConfirmDeleteDialog(
            title = "删除预设",
            message = "「角色扮演增强」将被永久删除，此操作不可恢复。",
            onDismiss = {},
            onConfirm = {},
        )
    }
}

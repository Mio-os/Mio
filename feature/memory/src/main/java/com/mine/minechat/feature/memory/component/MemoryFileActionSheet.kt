package com.mine.minechat.feature.memory.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.R

// 记忆文件行三点动作弹层（三级列表共用）：委托公共 EntityActionSheet，删除转确认弹窗（同知识库页手法）
@Composable
internal fun MemoryFileActionSheet(
    file: MemoryFile,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = file.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.memory_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = file.name.take(1),
    )
}

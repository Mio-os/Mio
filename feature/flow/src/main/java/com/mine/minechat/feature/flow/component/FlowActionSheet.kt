package com.mine.minechat.feature.flow.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.FlowGraph
import com.mine.minechat.feature.flow.R

/**
 * 流程图列表三点动作弹层（委托公共 EntityActionSheet，全项目唯一标准——知识库同款）：
 * 删除（转确认弹窗），首字头像头。
 */
@Composable
internal fun FlowActionSheet(
    flow: FlowGraph,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = flow.name.ifBlank { flow.id },
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.flow_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = flow.name.ifBlank { flow.id }.take(1),
    )
}

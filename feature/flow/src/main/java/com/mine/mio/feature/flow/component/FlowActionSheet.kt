package com.mine.mio.feature.flow.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.AppIcons
import com.mine.mio.core.model.FlowGraph
import com.mine.mio.feature.flow.R

// 流程图列表三点动作弹层：委托公共 EntityActionSheet，删除转确认弹窗。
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

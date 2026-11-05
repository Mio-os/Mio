package com.mine.minechat.feature.knowledge.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.knowledge.KnowledgeSummary
import com.mine.minechat.feature.knowledge.R

// 知识库列表三点动作弹层：委托公共 EntityActionSheet，删除转确认弹窗
@Composable
internal fun KnowledgeActionSheet(
    summary: KnowledgeSummary,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = summary.knowledgeBase.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.knowledge_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = summary.knowledgeBase.name.take(1),
    )
}

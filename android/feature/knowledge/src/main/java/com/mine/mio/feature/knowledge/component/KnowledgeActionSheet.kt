package com.mine.mio.feature.knowledge.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.feature.knowledge.KnowledgeSummary
import com.mine.mio.feature.knowledge.R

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
                icon = LocalMioIconPack.current.resolve(MioIconKey.Delete),
                label = stringResource(R.string.knowledge_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = summary.knowledgeBase.name.take(1),
    )
}

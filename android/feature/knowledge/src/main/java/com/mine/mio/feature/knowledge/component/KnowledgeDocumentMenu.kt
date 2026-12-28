package com.mine.mio.feature.knowledge.component

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.feature.knowledge.R

@Composable
internal fun KnowledgeDocumentMenu(
    title: String,
    canRetry: Boolean,
    onRename: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
) {
    var showSheet by remember { mutableStateOf(false) }
    val iconPack = LocalMioIconPack.current
    MioIconButton(onClick = { showSheet = true }) {
        Icon(iconPack.resolve(MioIconKey.MoreVertical), contentDescription = stringResource(R.string.knowledge_doc_more))
    }
    if (showSheet) {
        val actions = buildList {
            add(
                SheetAction(iconPack.resolve(MioIconKey.SettingsEdit), stringResource(R.string.knowledge_doc_rename)) {
                    showSheet = false
                    onRename()
                },
            )
            if (canRetry) {
                add(
                    SheetAction(iconPack.resolve(MioIconKey.Refresh), stringResource(R.string.knowledge_doc_retry)) {
                        showSheet = false
                        onRetry()
                    },
                )
            }
            add(
                SheetAction(iconPack.resolve(MioIconKey.Delete), stringResource(R.string.knowledge_delete), destructive = true) {
                    showSheet = false
                    onDelete()
                },
            )
        }
        EntityActionSheet(
            title = title,
            actions = actions,
            onDismiss = { showSheet = false },
        )
    }
}

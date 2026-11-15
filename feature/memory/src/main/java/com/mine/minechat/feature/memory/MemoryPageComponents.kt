package com.mine.minechat.feature.memory

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.ConfirmDeleteDialog
import com.mine.minechat.core.designsystem.component.SegmentTabAction
import com.mine.minechat.core.designsystem.component.SettingsTabsPage
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.feature.memory.component.MemoryFileActionSheet
import com.mine.minechat.feature.memory.component.MemoryTabBody


@Composable
internal fun MemoryStandalonePage(
    title: String,
    tab: Int,
    onTabSelect: (Int) -> Unit,
    onBack: () -> Unit,
    onAddFile: () -> Unit,
    onShowHistory: () -> Unit,
    onOrganize: () -> Unit,
    organizeLabel: String,
    content: @Composable ColumnScope.(Int) -> Unit,
) {
        SettingsTabsPage(
            title = title,
            onBack = onBack,
            tabs = listOf(
                stringResource(R.string.assistant_memory_tab_view),
                stringResource(R.string.assistant_memory_tab_comprehensive),
            ),
            selectedTab = tab,
            onTabSelect = onTabSelect,
            // 顶栏只留「新建」；历史/手动沉淀挪到底部两圆
            topBarActions = {
                IconButton(onClick = onAddFile) {
                    Icon(AppIcons.Add, contentDescription = stringResource(R.string.memory_tab_add_file))
                }
            },
            bottomBarLeading = {
                SegmentTabAction(
                    icon = AppIcons.History,
                    contentDescription = stringResource(R.string.memory_history_title),
                    onClick = onShowHistory,
                )
            },
            bottomBarTrailing = {
                SegmentTabAction(
                    icon = AppIcons.Refresh,
                    contentDescription = organizeLabel,
                    onClick = onOrganize,
                )
            },
            content = content,
        )
}

@Composable
internal fun MemoryFileMenus(
    menuFor: MemoryFile?,
    onDismiss: () -> Unit,
    onDeleteFile: (MemoryFile) -> Unit,
) {
    var confirmFor by remember { mutableStateOf<MemoryFile?>(null) }
    menuFor?.let { target ->
        MemoryFileActionSheet(
            file = target,
            onDelete = {
                confirmFor = target
                onDismiss()
            },
            onDismiss = { onDismiss() },
        )
    }
    confirmFor?.let { target ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.memory_delete_title),
            message = stringResource(R.string.memory_delete_message, target.name),
            onDismiss = { confirmFor = null },
            onConfirm = {
                onDeleteFile(target)
                confirmFor = null
            },
        )
    }
}

package com.mine.mio.feature.assistant.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.designsystem.component.ConfirmDeleteDialog
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityCard
import com.mine.mio.core.designsystem.component.MioIconButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.designsystem.component.sharedBoundsTransition
import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.assistant.AssistantActionSheet
import com.mine.mio.feature.assistant.AssistantListItem
import com.mine.mio.feature.assistant.AssistantUiState
import com.mine.mio.feature.assistant.AssistantViewModel
import com.mine.mio.feature.assistant.R
import com.mine.mio.feature.assistant.navigation.assistantAvatarSharedKey
import com.mine.mio.feature.assistant.navigation.assistantNameSharedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

private const val ASSISTANT_EXPORT_TAG = "AssistantCardExport"

@Composable
internal fun rememberAssistantCardExport(viewModel: AssistantViewModel): (String) -> Unit {
    val context = LocalContext.current
    val snackbar = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = try {
                    withContext(Dispatchers.IO) {
                        viewModel.writePendingExport(context.contentResolver, uri)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MineLog.w(ASSISTANT_EXPORT_TAG, "export character card failed: uri=$uri", e)
                    false
                }
                val message = if (ok) R.string.assistant_export_success else R.string.assistant_export_failed
                val type = if (ok) AppSnackbarType.Success else AppSnackbarType.Error
                snackbar.show(context.getString(message), type)
            }
        }
    }
    return { id -> viewModel.onExport(id) { fileName -> launcher.launch(fileName) } }
}

// 列表页无状态骨架：SettingsPage + 空态 EmptyStateHint；弹层与删除确认是私有子件。
@Composable
internal fun AssistantListContent(
    uiState: AssistantUiState,
    onBack: () -> Unit,
    onCreateClick: () -> Unit,
    onAssistantClick: (String) -> Unit,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var menuFor by remember { mutableStateOf<AssistantListItem?>(null) }
    var deleteFor by remember { mutableStateOf<AssistantListItem?>(null) }

    SettingsPage(
        title = stringResource(R.string.assistant_title),
        onBack = onBack,
        topBarActions = {
            MioIconButton(onClick = onCreateClick) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Add),
                    contentDescription = stringResource(R.string.assistant_create),
                )
            }
        },
        contentScrollable = !uiState.loaded || uiState.assistants.isNotEmpty(),
    ) {
        com.mine.mio.core.designsystem.component.LoadableListContent(
            loaded = uiState.loaded,
            isEmpty = uiState.assistants.isEmpty(),
            emptyText = stringResource(R.string.assistant_empty),
        ) {
            AssistantCards(uiState.assistants, onAssistantClick) { menuFor = it }
        }
    }

    AssistantMenuSheet(
        menuFor = menuFor,
        onCopy = onCopy,
        onExport = onExport,
        onDeleteRequest = { deleteFor = it },
        onDismiss = { menuFor = null },
    )
    AssistantDeleteDialog(
        deleteFor = deleteFor,
        onDismiss = { deleteFor = null },
        onDelete = onDelete,
    )
}

@Composable
private fun AssistantCards(
    assistants: List<AssistantListItem>,
    onAssistantClick: (String) -> Unit,
    onMore: (AssistantListItem) -> Unit,
) {
    // 列表卡片间距 spacingS（比骨架默认档紧一档）
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s)) {
        assistants.forEach { a ->
            EntityCard(
                title = a.name,
                // 名称与头像同挂共享 key，点进详情页时配对飞行
                titleModifier = Modifier.sharedBoundsTransition(assistantNameSharedKey(a.id)),
                onClick = { onAssistantClick(a.id) },
                iconImage = a.avatar.takeIf { it.isNotBlank() },
                iconModifier = Modifier.sharedElementTransition(assistantAvatarSharedKey(a.id)),
                onMore = { onMore(a) },
            )
        }
    }
}

// 三点操作弹层：复制 / 导出 / 删除。
@Composable
private fun AssistantMenuSheet(
    menuFor: AssistantListItem?,
    onCopy: (String) -> Unit,
    onExport: (String) -> Unit,
    onDeleteRequest: (AssistantListItem) -> Unit,
    onDismiss: () -> Unit,
) {
    menuFor ?: return
    AssistantActionSheet(
        assistant = menuFor,
        onCopy = {
            onCopy(menuFor.id)
            onDismiss()
        },
        onExport = {
            onExport(menuFor.id)
            onDismiss() // 拉起文件选择器即收起弹层
        },
        onDelete = {
            onDeleteRequest(menuFor)
            onDismiss()
        },
        onDismiss = onDismiss,
    )
}

// 删除确认弹窗（公共 ConfirmDeleteDialog）。
@Composable
private fun AssistantDeleteDialog(
    deleteFor: AssistantListItem?,
    onDismiss: () -> Unit,
    onDelete: (String) -> Unit,
) {
    deleteFor ?: return
    ConfirmDeleteDialog(
        title = stringResource(R.string.assistant_delete_title),
        message = stringResource(R.string.assistant_delete_message, deleteFor.name),
        onDismiss = onDismiss,
        onConfirm = {
            onDelete(deleteFor.id)
            onDismiss()
        },
    )
}

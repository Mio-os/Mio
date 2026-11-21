package com.mine.minechat.feature.worldbook.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CreateImportDialog
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.feature.worldbook.R
import com.mine.minechat.feature.worldbook.WorldBookListItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

// 列表三点操作弹层：导出独立 lorebook JSON / 删除。
@Composable
internal fun WorldBookActionSheet(
    book: WorldBookListItem,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = book.name,
        actions = listOf(
            SheetAction(
                icon = AppIcons.Composer_File,
                label = stringResource(R.string.worldbook_export),
                onClick = onExport,
            ),
            SheetAction(
                icon = AppIcons.Settings_Delete,
                label = stringResource(R.string.worldbook_delete),
                destructive = true,
                onClick = onDelete,
            ),
        ),
        onDismiss = onDismiss,
        avatarText = book.name.take(1),
    )
}

// 添加世界书弹窗宿主：名称草稿 + 导入文件选择；失败经回调交 Screen 提示，弹窗本体为公共 CreateImportDialog。
@Composable
internal fun WorldBookCreateDialogHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onImport: (JsonElement, String) -> Unit,
    onImportFailed: () -> Unit,
) {
    if (!visible) return
    val context = LocalContext.current
    var createName by remember { mutableStateOf("") }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?.toString(Charsets.UTF_8) ?: error("无法读取文件")
                Json.parseToJsonElement(text)
            }.onSuccess { root ->
                onImport(root, createName)
                onDismiss()
            }.onFailure { onImportFailed() }
        }
    }

    CreateImportDialog(
        title = stringResource(R.string.worldbook_create),
        nameLabel = stringResource(R.string.worldbook_name_label),
        createLabel = stringResource(R.string.worldbook_create_confirm),
        importLabel = stringResource(R.string.worldbook_import),
        name = createName,
        onNameChange = { createName = it },
        onCreateClick = {
            onCreate(createName)
            onDismiss()
        },
        onImportClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
        onDismiss = onDismiss,
    )
}

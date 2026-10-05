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

/**
 * 列表三点操作（委托公共 EntityActionSheet，2026-09-18 上提归一）：导出 / 删除，首字头像头。
 * 导出 = 独立 lorebook JSON（往返无损，2026-10-02）。
 * 书级启用开关已退役（休眠字段无 UI）——全局书用不用由助手绑定/解绑决定。
 */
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

/**
 * 添加世界书弹窗宿主：名称草稿 + 导入文件选择器（OpenDocument → 解析 JsonElement
 * 后回调）。读取/解析失败经 [onImportFailed] 交 Screen 提示条告知（弹窗不关，可换
 * 文件重试）；映射/落库的成败由 VM 经 [onImport] 的结果回调回传——与
 * PresetCreateDialogHost 同款，导入全程无静默失败。
 * 弹窗随 [visible] 进出组合，关闭即丢弃名称草稿（Screen 只持布尔）。
 * [onImport] 第二参 = 弹窗名称草稿（JSON 无 name 时的回落名）。
 * 弹窗本体 = 公共 CreateImportDialog（2026-09-18 上提归一，私有副本已删）。
 */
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

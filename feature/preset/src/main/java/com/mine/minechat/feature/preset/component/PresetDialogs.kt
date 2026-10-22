package com.mine.minechat.feature.preset.component

import android.provider.OpenableColumns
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
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.feature.preset.PresetListItem
import com.mine.minechat.feature.preset.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * 三点操作弹层（委托公共 EntityActionSheet，2026-09-18 上提归一）：复制 / 导出 / 删除。
 * 导出点击不关弹层——文件选择器回调后再统一收起（导出流程见 PresetScreen）。
 * 内置默认预设（[BUILTIN_PRESET_ID]）**不给删除入口**（复制一份后可随意改删复制件；
 * 仓储层另有可读错误防线），复制/导出照常。
 */
@Composable
internal fun PresetActionSheet(
    preset: PresetListItem,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    EntityActionSheet(
        title = preset.name,
        actions = buildList {
            add(
                SheetAction(
                    icon = AppIcons.Chat_CopyOutline,
                    label = stringResource(R.string.preset_copy),
                    onClick = onCopy,
                ),
            )
            add(
                SheetAction(
                    icon = AppIcons.Composer_File,
                    label = stringResource(R.string.preset_export),
                    onClick = onExport,
                ),
            )
            if (preset.id != BUILTIN_PRESET_ID) {
                add(
                    SheetAction(
                        icon = AppIcons.Settings_Delete,
                        label = stringResource(R.string.preset_delete),
                        destructive = true,
                        onClick = onDelete,
                    ),
                )
            }
        },
        onDismiss = onDismiss,
    )
}

/**
 * 添加预设弹窗宿主：名称草稿 + 导入文件选择器（OpenDocument → 解析 JsonElement +
 * 读文件显示名后回调，显示名供 VM 命名回落）。读取/解析失败经 [onImportFailed]
 * 交 Screen 提示条告知（弹窗不关，可换文件重试）；映射/落库的成败由 VM 经
 * [onImport] 的结果回调回传，同样落提示条——导入全程无静默失败。
 * 弹窗随 [visible] 进出组合，关闭即丢弃名称草稿（Screen 只持布尔）。
 * 弹窗本体 = 公共 CreateImportDialog（2026-09-18 上提归一，私有副本已删）。
 */
@Composable
internal fun PresetCreateDialogHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onImport: (JsonElement, String?) -> Unit,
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
                val resolver = context.contentResolver
                // 文件显示名（VM 命名回落用，助手导入同款查询）；取不到则 null
                val fileName = resolver.query(uri, null, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (column >= 0) cursor.getString(column) else null
                    } else null
                } ?: uri.lastPathSegment
                val text = resolver.openInputStream(uri)?.use { it.readBytes() }
                    ?.toString(Charsets.UTF_8) ?: error("无法读取文件")
                fileName to Json.parseToJsonElement(text)
            }.onSuccess { (fileName, root) ->
                onImport(root, fileName)
                onDismiss()
            }.onFailure { onImportFailed() }
        }
    }

    CreateImportDialog(
        title = stringResource(R.string.preset_create),
        nameLabel = stringResource(R.string.preset_name_label),
        createLabel = stringResource(R.string.preset_create_confirm),
        importLabel = stringResource(R.string.preset_import),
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

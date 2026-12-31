package com.mine.mio.feature.preset.component

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.CreateImportDialog
import com.mine.mio.core.designsystem.component.EntityActionSheet
import com.mine.mio.core.designsystem.component.SheetAction
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.feature.preset.PresetListItem
import com.mine.mio.feature.preset.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

// 三点操作弹层：复制 / 导出 / 删除；内置默认预设不给删除入口
@Composable
internal fun PresetActionSheet(
    preset: PresetListItem,
    onCopy: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val iconPack = LocalMioIconPack.current
    EntityActionSheet(
        title = preset.name,
        actions = buildList {
            add(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.Copy),
                    label = stringResource(R.string.preset_copy),
                    onClick = onCopy,
                ),
            )
            add(
                SheetAction(
                    icon = iconPack.resolve(MioIconKey.Export),
                    label = stringResource(R.string.preset_export),
                    onClick = onExport,
                ),
            )
            if (preset.id !in BUILTIN_PRESET_IDS) {
                add(
                    SheetAction(
                        icon = iconPack.resolve(MioIconKey.Delete),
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

// 添加预设弹窗宿主：名称草稿 + 导入文件选择器；导入成败经回调落提示条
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
    val scope = rememberCoroutineScope()
    var createName by remember { mutableStateOf("") }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val parsed = try {
                    withContext(Dispatchers.IO) {
                        val resolver = context.contentResolver
                        // 文件显示名（VM 命名回落用）；取不到则 null
                        val fileName = resolver.query(uri, null, null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) {
                                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                if (column >= 0) cursor.getString(column) else null
                            } else null
                        } ?: uri.lastPathSegment
                        val text = resolver.openInputStream(uri)?.use {
                            readStreamBounded(it, MAX_PRESET_IMPORT_BYTES, "预设文件")
                        }?.toString(Charsets.UTF_8) ?: error("无法读取文件")
                        fileName to Json.parseToJsonElement(text)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    MineLog.w("PresetDialogs", "导入预设失败: uri=$uri", e)
                    null
                }
                if (parsed != null) {
                    onImport(parsed.second, parsed.first)
                    onDismiss()
                } else {
                    onImportFailed()
                }
            }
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

private const val MAX_PRESET_IMPORT_BYTES = 16 * 1024 * 1024

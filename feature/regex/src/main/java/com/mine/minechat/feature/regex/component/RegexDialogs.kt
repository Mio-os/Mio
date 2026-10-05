package com.mine.minechat.feature.regex.component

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
import com.mine.minechat.feature.regex.R
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * 添加脚本弹窗宿主：名称草稿 + 导入文件选择器（OpenDocument → 解析 JsonElement
 * 后回调，解析失败静默——与 PresetCreateDialogHost 同款交互）。
 * 弹窗随 [visible] 进出组合，关闭即丢弃名称草稿（Screen 只持布尔）。
 * [onImport] 第二参 = 弹窗名称草稿（JSON 无名时的回落名）。
 * 弹窗本体 = 公共 CreateImportDialog（2026-09-18 上提归一，私有副本已删）；
 * 名称可留空（VM 回落「新建脚本」）；新建落库后进编辑器续编。
 */
@Composable
internal fun RegexCreateDialogHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onImport: (JsonElement, String) -> Unit,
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
            }
        }
    }

    CreateImportDialog(
        title = stringResource(R.string.regex_create_title),
        nameLabel = stringResource(R.string.regex_name_label),
        createLabel = stringResource(R.string.regex_create),
        importLabel = stringResource(R.string.regex_import),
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

package com.mine.mio.feature.regex.component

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
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.readStreamBounded
import com.mine.mio.feature.regex.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

// 添加脚本弹窗宿主：名称草稿 + 导入文件选择器；关闭即丢弃草稿
@Composable
internal fun RegexCreateDialogHost(
    visible: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
    onImport: (JsonElement, String) -> Unit,
) {
    if (!visible) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var createName by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            importError = null
            scope.launch {
                val parsed = try {
                    withContext(Dispatchers.IO) {
                        val text = context.contentResolver.openInputStream(uri)?.use {
                            readStreamBounded(it, MAX_REGEX_IMPORT_BYTES, "正则脚本")
                        }?.toString(Charsets.UTF_8) ?: error("无法读取文件")
                        Json.parseToJsonElement(text)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Exception) {
                    MineLog.w("RegexDialogs", "导入显示正则失败: ${err.message}")
                    importError = "导入失败：${err.message ?: "无效的 JSON 文件"}"
                    null
                }
                if (parsed != null) {
                    onImport(parsed, createName)
                    onDismiss()
                }
            }
        }
    }

    CreateImportDialog(
        title = stringResource(R.string.regex_create_title),
        nameLabel = stringResource(R.string.regex_name_label),
        createLabel = stringResource(R.string.regex_create),
        importLabel = stringResource(R.string.regex_import),
        name = createName,
        onNameChange = {
            createName = it
            importError = null
        },
        onCreateClick = {
            onCreate(createName)
            onDismiss()
        },
        onImportClick = {
            importError = null
            importLauncher.launch(arrayOf("application/json", "*/*"))
        },
        onDismiss = onDismiss,
        errorMessage = importError,
    )
}

internal const val MAX_REGEX_IMPORT_BYTES = 8 * 1024 * 1024

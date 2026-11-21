package com.mine.minechat.feature.tools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EntityActionSheet
import com.mine.minechat.core.designsystem.component.SheetAction
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.plugin.DevPlugin
import com.mine.minechat.core.plugin.PluginManifest
import com.mine.minechat.core.plugin.PluginToolSpec
import java.io.File

// 插件导入宿主（2026-11-09 改形）：「+」出二选一动作面板（zip 导入 / 从工作环境安装）+
// 生成区候选选择弹窗 + 授权安装弹窗 + 导入失败提示——插件导入全链 UI 收拢一处，ToolsHubScreen 只留开关。
@Composable
internal fun PluginImportHost(
    viewModel: PluginViewModel,
    sheetVisible: Boolean,
    onDismissSheet: () -> Unit,
) {
    val context = LocalContext.current
    val staged by viewModel.staged.collectAsStateWithLifecycle()
    val devPlugins by viewModel.devPlugins.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    var showDevPicker by remember { mutableStateOf(false) }

    // zip 导入：SAF 选包 → 暂存预检 → 授权弹窗（D6 安装门）
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()?.let(viewModel::importZip)
        }
    }

    if (sheetVisible) {
        EntityActionSheet(
            title = stringResource(R.string.tools_plugin_import),
            actions = listOf(
                SheetAction(
                    icon = AppIcons.Add,
                    label = stringResource(R.string.tools_plugin_import_zip),
                    onClick = {
                        zipPicker.launch(arrayOf("application/zip", "application/octet-stream"))
                        onDismissSheet()
                    },
                ),
                SheetAction(
                    icon = AppIcons.Settings_Knowledge,
                    label = stringResource(R.string.tools_plugin_install_dev),
                    onClick = {
                        viewModel.scanDevPlugins()
                        showDevPicker = true
                        onDismissSheet()
                    },
                ),
            ),
            onDismiss = onDismissSheet,
        )
    }

    if (showDevPicker) {
        PluginDevPickerDialog(
            candidates = devPlugins,
            onPick = {
                viewModel.stageDev(it)
                showDevPicker = false
            },
            onDismiss = { showDevPicker = false },
        )
    }

    staged?.let { pending ->
        PluginInstallDialog(
            staged = pending,
            onConfirm = viewModel::confirmInstall,
            onCancel = viewModel::cancelInstall,
        )
    }
    error?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(R.string.tools_plugin_error_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.tools_plugin_cancel))
                }
            },
        )
    }
}

// 生成区候选选择：空 = 可读提示（去工作环境写 manifest.json + main.js）。
@Composable
private fun PluginDevPickerDialog(
    candidates: List<DevPlugin>,
    onPick: (DevPlugin) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tools_plugin_install_dev)) },
        text = {
            if (candidates.isEmpty()) {
                Text(stringResource(R.string.tools_plugin_dev_empty))
            } else {
                Column {
                    candidates.forEach { dev ->
                        ListItem(
                            headlineContent = { Text(dev.manifest.name) },
                            supportingContent = { Text("${dev.envName} · v${dev.manifest.version}") },
                            modifier = Modifier.clickable { onPick(dev) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.tools_plugin_cancel)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun PluginDevPickerPreview() {
    MineChatTheme {
        PluginDevPickerDialog(
            candidates = listOf(
                DevPlugin(
                    manifest = PluginManifest(
                        id = "weather",
                        name = "天气",
                        version = "1.0.0",
                        tools = listOf(PluginToolSpec(name = "weather_query", description = "查天气")),
                    ),
                    dir = File("."),
                    envName = "主工作区",
                ),
            ),
            onPick = {},
            onDismiss = {},
        )
    }
}

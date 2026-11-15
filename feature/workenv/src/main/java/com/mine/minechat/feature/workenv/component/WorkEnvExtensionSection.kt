package com.mine.minechat.feature.workenv.component

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.WideCapsule
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

// M6「工作区拓展」分区（配置页签底部）：全局文件访问 / 原生 shell 两开关 + 目录子集气泡。
// 设置跳转与 SAF 选择器在本件注册；状态与持久化归 VM。
internal data class WorkEnvExtensionActions(
    val onGlobalChange: (Boolean) -> Unit = {},
    val onNativeShellChange: (Boolean) -> Unit = {},
    val onPermissionState: (Boolean) -> Unit = {},
    val onDirectoryPicked: (String, String?) -> Unit = { _, _ -> },
    val onDirectoryClear: () -> Unit = {},
    val onProjectDirectoryPicked: (String?) -> Unit = {},
    val onProjectDirectoryReset: () -> Unit = {},
)

@Composable
internal fun WorkEnvExtensionSection(
    uiState: WorkEnvDetailUiState,
    actions: WorkEnvExtensionActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var pendingEnableGlobal by remember { mutableStateOf(false) }
    val granted = uiState.allFilesGranted

    fun afterPermission() {
        val now = ExtensionStorage.isGranted(context)
        actions.onPermissionState(now)
        if (now && pendingEnableGlobal) actions.onGlobalChange(true)
        pendingEnableGlobal = false
    }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { afterPermission() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { afterPermission() }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            actions.onDirectoryPicked(uri.toString(), ExtensionStorage.resolveTreePath(context, uri))
        }
    }

    val projectLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) actions.onProjectDirectoryPicked(ExtensionStorage.resolveTreePath(context, uri))
    }
    fun requestAllFiles(enableExtension: Boolean) {
        pendingEnableGlobal = enableExtension
        val legacy = ExtensionStorage.legacyPermissions()
        if (legacy.isEmpty()) {
            val intent = ExtensionStorage.managementIntent(context)
            runCatching { settingsLauncher.launch(intent) }.onFailure {
                runCatching { context.startActivity(intent) }
                afterPermission()
            }
        } else {
            runCatching { permissionLauncher.launch(legacy) }.onFailure { afterPermission() }
        }
    }

    LaunchedEffect(uiState.extensionGlobal) {
        actions.onPermissionState(ExtensionStorage.isGranted(context))
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        WorkEnvProjectDirectory(
            uiState, { projectLauncher.launch(null) }, actions.onProjectDirectoryReset, { requestAllFiles(false) },
        )
        CardGroup(title = { Text(stringResource(R.string.workenv_extension_section)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.workenv_extension_global)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(
                                if (granted) R.string.workenv_extension_global_on
                                else R.string.workenv_extension_global_off,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    }
                },
                trailingContent = {
                    Switch(
                        checked = uiState.extensionGlobal && granted,
                        onCheckedChange = { checked ->
                            if (!checked) {
                                actions.onGlobalChange(false)
                            } else if (granted) {
                                actions.onGlobalChange(true)
                            } else {
                                requestAllFiles(true)
                            }
                        },
                    )
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.workenv_extension_native)) },
                supportingContent = {
                    Text(
                        text = stringResource(
                            if (uiState.extensionNativeUsable) R.string.workenv_extension_native_on
                            else R.string.workenv_extension_native_blocked,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.textColors.secondary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = uiState.extensionNativeShell,
                        enabled = uiState.extensionNativeUsable,
                        onCheckedChange = actions.onNativeShellChange,
                    )
                },
            )
            item(
                onClick = if (uiState.extensionGlobal && granted) {
                    { treeLauncher.launch(null) }
                } else {
                    null
                },
                // 长按清除子集（回到「全盘」）
                onLongClick = if (uiState.extensionPath.isNotBlank()) actions.onDirectoryClear else null,
                headlineContent = { Text(stringResource(R.string.workenv_extension_directory)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(R.string.workenv_extension_directory_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                        WideCapsule(
                            text = uiState.extensionPath.takeIf { it.isNotBlank() },
                            noneText = stringResource(
                                if (uiState.extensionGlobal) R.string.workenv_extension_directory_all
                                else R.string.workenv_extension_directory_none,
                            ),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun WorkEnvProjectDirectory(
    state: WorkEnvDetailUiState,
    onPick: () -> Unit,
    onReset: () -> Unit,
    onRequestPermission: () -> Unit,
) {
    CardGroup(title = { Text(stringResource(R.string.workenv_project_directory)) }) {
        item(
            onClick = onPick,
            headlineContent = { Text(stringResource(R.string.workenv_project_pick)) },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                    Text(state.projectDirectory.ifEmpty { stringResource(R.string.workenv_project_private) })
                    if (!state.projectAvailable) {
                        Text(stringResource(R.string.workenv_project_unavailable))
                    }
                }
            },
        )
        if (state.projectDirectory.isNotEmpty()) {
            item(
                onClick = onReset,
                headlineContent = { Text(stringResource(R.string.workenv_project_reset)) },
            )
        }
        if (!state.allFilesGranted) {
            item(
                onClick = onRequestPermission,
                headlineContent = { Text(stringResource(R.string.workenv_project_permission)) },
                supportingContent = { Text(stringResource(R.string.workenv_project_permission_hint)) },
            )
        }
    }
}

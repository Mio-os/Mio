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
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

/**
 * M6「工作区拓展」分区（配置页签底部，容器配置之后）。
 *
 * 两个开关 + 一个子集气泡：
 * 1. **启用全局文件访问**：开 = 申请 `MANAGE_EXTERNAL_STORAGE`（30+）/ 读写存储（26–29）；
 * 2. **启用原生 Android Shell**：仅「已授权 + 全局 + 无子集」可开（原生 shell 无目录围栏）；
 * 3. **限定工作目录**（可选）：SAF 选树 → 真实路径；选了 = AI 只能在这棵树里工作，原生 shell 自动禁用。
 *
 * 系统设置跳转 / SAF 选择器都在本件注册（UI 层才有 Context）；状态与持久化归 VM。
 */
internal data class WorkEnvExtensionActions(
    val onGlobalChange: (Boolean) -> Unit = {},
    val onNativeShellChange: (Boolean) -> Unit = {},
    val onPermissionState: (Boolean) -> Unit = {},
    val onDirectoryPicked: (String, String?) -> Unit = { _, _ -> },
    val onDirectoryClear: () -> Unit = {},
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

    LaunchedEffect(uiState.extensionGlobal) {
        actions.onPermissionState(ExtensionStorage.isGranted(context))
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                pendingEnableGlobal = true
                                val legacy = ExtensionStorage.legacyPermissions()
                                if (legacy.isEmpty()) {
                                    // OEM 可能裁掉某个设置页：先 resolve，再兜底 catch，绝不让
                                    // ActivityNotFoundException 杀进程（2026-11-01 真机闪退根因）。
                                    val intent = ExtensionStorage.managementIntent(context)
                                    runCatching { settingsLauncher.launch(intent) }
                                        .onFailure {
                                            runCatching { context.startActivity(intent) }
                                            pendingEnableGlobal = false
                                            actions.onPermissionState(ExtensionStorage.isGranted(context))
                                        }
                                } else {
                                    runCatching { permissionLauncher.launch(legacy) }
                                        .onFailure {
                                            pendingEnableGlobal = false
                                            actions.onPermissionState(ExtensionStorage.isGranted(context))
                                        }
                                }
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                // 长按清除子集（允许回到「全盘」）
                onLongClick = if (uiState.extensionPath.isNotBlank()) actions.onDirectoryClear else null,
                headlineContent = { Text(stringResource(R.string.workenv_extension_directory)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(R.string.workenv_extension_directory_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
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

package com.mine.minechat.feature.workenv.component

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.workenv.R
import com.mine.minechat.feature.workenv.WorkEnvDetailUiState

// 工作区拓展只管理共享存储和原生 Shell 的可用范围。
// 系统授权跳转留在组件，开关状态由 VM 保存。
internal data class WorkEnvExtensionActions(
    val onGlobalChange: (Boolean) -> Unit = {},
    val onNativeShellChange: (Boolean) -> Unit = {},
    val onPermissionState: (Boolean) -> Unit = {},
)

@Composable
internal fun WorkEnvExtensionSection(
    uiState: WorkEnvDetailUiState,
    actions: WorkEnvExtensionActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val granted = uiState.allFilesGranted

    fun afterPermission() {
        val now = ExtensionStorage.isGranted(context)
        actions.onPermissionState(now)
    }

    val settingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { afterPermission() }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { afterPermission() }
    fun requestAllFiles() {
        val legacy = ExtensionStorage.legacyPermissions()
        if (legacy.isEmpty()) {
            runCatching { settingsLauncher.launch(ExtensionStorage.managementIntent(context)) }
                .onFailure { afterPermission() }
        } else {
            runCatching { permissionLauncher.launch(legacy) }.onFailure { afterPermission() }
        }
    }

    LaunchedEffect(uiState.extensionGlobal) {
        actions.onPermissionState(ExtensionStorage.isGranted(context))
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Dimens.spacingL)) {
        CardGroup(title = { Text(stringResource(R.string.workenv_extension_section)) }) {
            item(
                onClick = if (uiState.extensionGlobal && !granted) { { requestAllFiles() } } else null,
                headlineContent = { Text(stringResource(R.string.workenv_extension_global)) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                        Text(
                            text = stringResource(
                                when {
                                    uiState.extensionGlobal && granted -> R.string.workenv_extension_global_on
                                    uiState.extensionGlobal -> R.string.workenv_extension_global_pending
                                    else -> R.string.workenv_extension_global_off
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.textColors.secondary,
                        )
                    }
                },
                trailingContent = {
                    Switch(
                        checked = uiState.extensionGlobal,
                        onCheckedChange = { checked ->
                            actions.onGlobalChange(checked)
                            if (checked && !granted) requestAllFiles()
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
        }
    }
}

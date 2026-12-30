package com.mine.mio.feature.tools

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import org.koin.androidx.compose.koinViewModel

private val TrailingChevronSize = 18.dp

// Device use 设置页：精简展示操控通道状态，权限配置与授权统一收口到「设置 → 权限」。
@Composable
fun MobileSettingsScreen(
    viewModel: MobileSettingsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onOpenPermissions: () -> Unit = {},
) {
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    val captureReady by viewModel.captureReady.collectAsStateWithLifecycle()
    val adbState by viewModel.adbState.collectAsStateWithLifecycle()
    val privilegeStatus by viewModel.privilegeStatus.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    MobileSettingsContent(
        enabled = enabled,
        captureReady = captureReady,
        adbState = adbState,
        privilegeStatus = privilegeStatus,
        onBack = onBack,
        onOpenPermissions = onOpenPermissions,
    )
}

@Composable
private fun MobileSettingsContent(
    enabled: Boolean,
    captureReady: Boolean,
    adbState: MobileAdbState,
    privilegeStatus: AndroidPrivilegeStatus,
    onBack: () -> Unit,
    onOpenPermissions: () -> Unit,
) {
    val (adbLabelRes, adbColor) = when (adbState) {
        MobileAdbState.READY -> R.string.tools_mobile_settings_adb_state_ready to MaterialTheme.textColors.success
        MobileAdbState.UNAUTHORIZED -> R.string.tools_mobile_settings_adb_state_unauthorized to MaterialTheme.textColors.warning
        MobileAdbState.UNAVAILABLE -> R.string.tools_mobile_settings_adb_state_unavailable to MaterialTheme.textColors.danger
    }
    val (privilegeLabel, privilegeColor) = privilegeOverviewPresentation(privilegeStatus)
    SettingsPage(title = stringResource(R.string.tools_mobile_settings_title), onBack = onBack) {
        CardGroup(title = { Text(stringResource(R.string.tools_mobile_settings_status_section)) }) {
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_accessibility_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_accessibility_desc)) },
                trailingContent = {
                    Text(
                        text = stringResource(
                            if (enabled) R.string.tools_mobile_settings_accessibility_state_on
                            else R.string.tools_mobile_settings_accessibility_state_off,
                        ),
                        color = if (enabled) MaterialTheme.textColors.success else MaterialTheme.textColors.danger,
                    )
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_capture_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_capture_desc)) },
                trailingContent = {
                    Text(
                        text = stringResource(
                            if (captureReady) R.string.tools_mobile_settings_capture_state_on
                            else R.string.tools_mobile_settings_capture_state_off,
                        ),
                        color = if (captureReady) MaterialTheme.textColors.success else MaterialTheme.textColors.danger,
                    )
                },
            )
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_adb_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_adb_desc)) },
                trailingContent = { Text(text = stringResource(adbLabelRes), color = adbColor) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_privilege_row)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_privilege_desc)) },
                trailingContent = { Text(text = privilegeLabel, color = privilegeColor) },
            )
        }
        CardGroup {
            item(
                onClick = onOpenPermissions,
                headlineContent = { Text(stringResource(R.string.tools_mobile_settings_open_permissions)) },
                supportingContent = { Text(stringResource(R.string.tools_mobile_settings_open_permissions_desc)) },
                trailingContent = {
                    Icon(
                        imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
                        contentDescription = null,
                        modifier = Modifier.size(TrailingChevronSize),
                        tint = MaterialTheme.styleColors.colorScheme.outline,
                    )
                },
            )
        }
    }
}

@Composable
private fun privilegeOverviewPresentation(status: AndroidPrivilegeStatus): Pair<String, Color> = when (status.effectiveTier) {
    AndroidPrivilegeTier.ROOT -> {
        val provider = status.rootProvider.ifBlank { "su" }
        stringResource(R.string.tools_mobile_settings_privilege_root, provider) to MaterialTheme.textColors.success
    }
    AndroidPrivilegeTier.ADB -> stringResource(R.string.tools_mobile_settings_privilege_adb) to MaterialTheme.textColors.success
    AndroidPrivilegeTier.STANDARD -> when (status.configuredTier) {
        AndroidPrivilegeTier.ROOT -> stringResource(R.string.tools_mobile_settings_privilege_root_unready) to MaterialTheme.textColors.warning
        AndroidPrivilegeTier.ADB -> stringResource(R.string.tools_mobile_settings_privilege_adb_unready) to MaterialTheme.textColors.warning
        AndroidPrivilegeTier.STANDARD -> stringResource(R.string.tools_mobile_settings_privilege_standard) to MaterialTheme.styleColors.colorScheme.outline
    }
}

@Preview(showBackground = true)
@Composable
private fun MobileSettingsPreview() {
    MioTheme {
        MobileSettingsContent(
            enabled = true,
            captureReady = false,
            adbState = MobileAdbState.READY,
            privilegeStatus = AndroidPrivilegeStatus(
                configuredTier = AndroidPrivilegeTier.ROOT,
                effectiveTier = AndroidPrivilegeTier.ROOT,
                rootAvailable = true,
                rootProvider = "Magisk",
            ),
            onBack = {},
            onOpenPermissions = {},
        )
    }
}

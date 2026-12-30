package com.mine.mio.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CardGroup
import com.mine.mio.core.designsystem.component.CardGroupScope
import com.mine.mio.core.designsystem.component.SegmentedChoiceRow
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.feature.settings.PermissionsUiState
import com.mine.mio.feature.settings.R

private val TrailingChevronSize = 18.dp

// 后台保活分区：通知 / 电池优化白名单 / 应用自启动 / ColorOS 关联启动。
@Composable
internal fun KeepAlivePermissionsGroup(
    snapshot: SystemPermissionSnapshot,
    onNotificationClick: () -> Unit,
    onPromotedNotificationClick: () -> Unit,
    onBatteryOptimizationClick: () -> Unit,
    onAutoStartClick: () -> Unit,
    onAssociatedStartClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val autoStartDesc = snapshot.autoStartPathHint
        ?: stringResource(R.string.permissions_autostart_desc)
    val associatedDesc = snapshot.associatedStartPathHint
        ?: stringResource(R.string.permissions_associated_start_desc)
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.permissions_section_keepalive)) }) {
        permissionBooleanItem(
            titleRes = R.string.permissions_notification,
            descRes = R.string.permissions_notification_desc,
            granted = snapshot.notificationAllowed,
            grantedRes = R.string.permissions_state_allowed,
            deniedRes = R.string.permissions_state_not_allowed,
            onClick = onNotificationClick,
        )
        if (snapshot.promotedNotificationSupported) {
            permissionBooleanItem(
                titleRes = R.string.permissions_promoted_notification,
                descRes = R.string.permissions_promoted_notification_desc,
                granted = snapshot.promotedNotificationAllowed,
                grantedRes = R.string.permissions_state_allowed,
                deniedRes = R.string.permissions_state_not_allowed,
                onClick = onPromotedNotificationClick,
            )
        }
        permissionBooleanItem(
            titleRes = R.string.permissions_battery,
            descRes = R.string.permissions_battery_desc,
            granted = snapshot.batteryOptimizationIgnored,
            grantedRes = R.string.permissions_state_whitelisted,
            deniedRes = R.string.permissions_state_not_whitelisted,
            onClick = onBatteryOptimizationClick,
        )
        permissionActionItem(
            titleRes = R.string.permissions_autostart,
            description = autoStartDesc,
            onClick = onAutoStartClick,
        )
        if (snapshot.hasAssociatedStart) {
            permissionActionItem(
                titleRes = R.string.permissions_associated_start,
                description = associatedDesc,
                onClick = onAssociatedStartClick,
            )
        }
    }
}

// 窗口与存储分区：悬浮窗（桌宠）/ 所有文件访问（工作环境外部存储）。
@Composable
internal fun WindowStoragePermissionsGroup(
    snapshot: SystemPermissionSnapshot,
    onOverlayClick: () -> Unit,
    onAllFilesClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.permissions_section_window_storage)) }) {
        permissionBooleanItem(
            titleRes = R.string.permissions_overlay,
            descRes = R.string.permissions_overlay_desc,
            granted = snapshot.overlayGranted,
            grantedRes = R.string.permissions_state_granted,
            deniedRes = R.string.permissions_state_denied,
            onClick = onOverlayClick,
        )
        permissionBooleanItem(
            titleRes = R.string.permissions_all_files,
            descRes = R.string.permissions_all_files_desc,
            granted = snapshot.allFilesGranted,
            grantedRes = R.string.permissions_state_granted,
            deniedRes = R.string.permissions_state_denied,
            onClick = onAllFilesClick,
        )
    }
}

// 设备操控与特权分区：无障碍 / 屏幕截图 / ADB（Shizuku）/ Root（su）及三档权限策略。
@Composable
internal fun DeviceControlPermissionsGroup(
    uiState: PermissionsUiState,
    onAccessibilityClick: () -> Unit,
    onCaptureClick: () -> Unit,
    onAdbClick: () -> Unit,
    onRootClick: () -> Unit,
    onSelectPrivilegeTier: (AndroidPrivilegeTier) -> Unit,
    onSelectDefaultTrack: (AndroidPrivilegeTier) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (adbLabelRes, adbColor) = adbStatusPresentation(uiState.adbState)
    val adbDescRes = if (uiState.adbState == MobileAdbState.UNAVAILABLE && !uiState.snapshot.shizukuInstalled) {
        R.string.permissions_adb_not_installed
    } else {
        R.string.permissions_adb_desc
    }
    val (rootLabel, rootColor) = rootStatusPresentation(uiState.privilegeStatus, uiState.probingRoot)
    val tierOptions = AndroidPrivilegeTier.entries
    val privilegeStatus = uiState.privilegeStatus
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.permissions_section_device)) }) {
        permissionBooleanItem(
            titleRes = R.string.permissions_accessibility,
            descRes = R.string.permissions_accessibility_desc,
            granted = uiState.accessibilityEnabled,
            grantedRes = R.string.permissions_state_enabled,
            deniedRes = R.string.permissions_state_disabled,
            onClick = onAccessibilityClick,
        )
        permissionBooleanItem(
            titleRes = R.string.permissions_capture,
            descRes = R.string.permissions_capture_desc,
            granted = uiState.captureReady,
            grantedRes = R.string.permissions_state_ready,
            deniedRes = R.string.permissions_state_denied,
            onClick = onCaptureClick,
        )
        permissionStatusItem(
            titleRes = R.string.permissions_adb,
            descRes = adbDescRes,
            statusRes = adbLabelRes,
            statusColor = adbColor,
            onClick = onAdbClick,
        )
        if (uiState.privilegeSupported) {
            item(
                onClick = if (uiState.probingRoot) null else onRootClick,
                headlineContent = { Text(stringResource(R.string.permissions_root)) },
                supportingContent = { Text(stringResource(R.string.permissions_root_desc)) },
                trailingContent = { PermissionStatusTrailing(label = rootLabel, color = rootColor) },
            )
            item(
                headlineContent = { Text(stringResource(R.string.permissions_privilege_tier)) },
                supportingContent = {
                    Column(modifier = Modifier.padding(top = Dimens.spacingS)) {
                        SegmentedChoiceRow(
                            options = tierOptions,
                            selected = privilegeStatus.configuredTier,
                            onSelect = onSelectPrivilegeTier,
                            label = { privilegeTierLabel(it) },
                        )
                    }
                },
            )
            if (privilegeStatus.configuredTier != AndroidPrivilegeTier.STANDARD) {
                item(
                    headlineContent = { Text(stringResource(R.string.permissions_privilege_default_track)) },
                    supportingContent = {
                        Column(modifier = Modifier.padding(top = Dimens.spacingS)) {
                            SegmentedChoiceRow(
                                options = tierOptions,
                                selected = privilegeStatus.defaultShellTrack.coerceAtMost(privilegeStatus.configuredTier),
                                onSelect = onSelectDefaultTrack,
                                selectable = { it.ordinal <= privilegeStatus.configuredTier.ordinal },
                                label = { defaultTrackLabel(it) },
                            )
                        }
                    },
                )
            }
        }
    }
}

// 常用运行时权限分区：相机 / 麦克风 / 位置信息。
@Composable
internal fun BasicRuntimePermissionsGroup(
    snapshot: SystemPermissionSnapshot,
    onCameraClick: () -> Unit,
    onRecordAudioClick: () -> Unit,
    onLocationClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardGroup(modifier = modifier, title = { Text(stringResource(R.string.permissions_section_basic)) }) {
        permissionBooleanItem(
            titleRes = R.string.permissions_camera,
            descRes = R.string.permissions_camera_desc,
            granted = snapshot.cameraGranted,
            grantedRes = R.string.permissions_state_granted,
            deniedRes = R.string.permissions_state_denied,
            onClick = onCameraClick,
        )
        permissionBooleanItem(
            titleRes = R.string.permissions_microphone,
            descRes = R.string.permissions_microphone_desc,
            granted = snapshot.recordAudioGranted,
            grantedRes = R.string.permissions_state_granted,
            deniedRes = R.string.permissions_state_denied,
            onClick = onRecordAudioClick,
        )
        permissionBooleanItem(
            titleRes = R.string.permissions_location,
            descRes = R.string.permissions_location_desc,
            granted = snapshot.locationGranted,
            grantedRes = R.string.permissions_state_granted,
            deniedRes = R.string.permissions_state_denied,
            onClick = onLocationClick,
        )
    }
}

@Composable
private fun adbStatusPresentation(state: MobileAdbState): Pair<Int, Color> = when (state) {
    MobileAdbState.READY -> R.string.permissions_state_granted to MaterialTheme.textColors.success
    MobileAdbState.UNAUTHORIZED -> R.string.permissions_state_denied to MaterialTheme.textColors.warning
    MobileAdbState.UNAVAILABLE -> R.string.permissions_state_stopped to MaterialTheme.textColors.danger
}

@Composable
private fun rootStatusPresentation(status: AndroidPrivilegeStatus, probing: Boolean): Pair<String, Color> = when {
    probing -> stringResource(R.string.permissions_state_probing) to MaterialTheme.styleColors.colorScheme.outline
    status.rootAvailable -> {
        val provider = status.rootProvider.ifBlank { "su" }
        stringResource(R.string.permissions_state_root_granted, provider) to MaterialTheme.textColors.success
    }
    status.suDetected -> stringResource(R.string.permissions_state_denied) to MaterialTheme.textColors.warning
    else -> stringResource(R.string.permissions_state_not_detected) to MaterialTheme.textColors.danger
}

@Composable
private fun privilegeTierLabel(tier: AndroidPrivilegeTier): String = when (tier) {
    AndroidPrivilegeTier.STANDARD -> stringResource(R.string.permissions_privilege_tier_standard)
    AndroidPrivilegeTier.ADB -> stringResource(R.string.permissions_privilege_tier_adb)
    AndroidPrivilegeTier.ROOT -> stringResource(R.string.permissions_privilege_tier_root)
}

@Composable
private fun defaultTrackLabel(tier: AndroidPrivilegeTier): String = when (tier) {
    AndroidPrivilegeTier.STANDARD -> stringResource(R.string.permissions_privilege_track_native)
    AndroidPrivilegeTier.ADB -> stringResource(R.string.permissions_privilege_tier_adb)
    AndroidPrivilegeTier.ROOT -> stringResource(R.string.permissions_privilege_tier_root)
}

private fun CardGroupScope.permissionBooleanItem(
    @StringRes titleRes: Int,
    @StringRes descRes: Int,
    granted: Boolean,
    @StringRes grantedRes: Int,
    @StringRes deniedRes: Int,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = { Text(stringResource(descRes)) },
        trailingContent = {
            PermissionStatusTrailing(
                label = stringResource(if (granted) grantedRes else deniedRes),
                color = if (granted) MaterialTheme.textColors.success else MaterialTheme.textColors.danger,
            )
        },
    )
}

private fun CardGroupScope.permissionStatusItem(
    @StringRes titleRes: Int,
    @StringRes descRes: Int,
    @StringRes statusRes: Int,
    statusColor: Color,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = { Text(stringResource(descRes)) },
        trailingContent = { PermissionStatusTrailing(label = stringResource(statusRes), color = statusColor) },
    )
}

private fun CardGroupScope.permissionActionItem(
    @StringRes titleRes: Int,
    description: String,
    onClick: () -> Unit,
) {
    item(
        onClick = onClick,
        headlineContent = { Text(stringResource(titleRes)) },
        supportingContent = { Text(description) },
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

@Composable
private fun PermissionStatusTrailing(label: String, color: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, color = color)
        Icon(
            imageVector = LocalMioIconPack.current.resolve(MioIconKey.ChevronRight),
            contentDescription = null,
            modifier = Modifier.size(TrailingChevronSize),
            tint = MaterialTheme.styleColors.colorScheme.outline,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PermissionSectionsPreview() {
    MioTheme {
        KeepAlivePermissionsGroup(
            snapshot = SystemPermissionSnapshot(
                notificationAllowed = true,
                promotedNotificationSupported = true,
                promotedNotificationAllowed = false,
                batteryOptimizationIgnored = false,
                hasAssociatedStart = true,
                autoStartPathHint = "设置 → 应用 → 应用自启动",
                associatedStartPathHint = "设置 → 应用 → 关联启动",
            ),
            onNotificationClick = {},
            onPromotedNotificationClick = {},
            onBatteryOptimizationClick = {},
            onAutoStartClick = {},
            onAssociatedStartClick = {},
        )
    }
}

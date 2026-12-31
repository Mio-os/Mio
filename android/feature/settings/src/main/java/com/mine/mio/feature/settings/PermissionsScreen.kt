package com.mine.mio.feature.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.feature.settings.component.BasicRuntimePermissionsGroup
import com.mine.mio.feature.settings.component.DeviceControlPermissionsGroup
import com.mine.mio.feature.settings.component.KeepAlivePermissionsGroup
import com.mine.mio.feature.settings.component.WindowStoragePermissionsGroup
import org.koin.androidx.compose.koinViewModel

// 全局权限设置页：统一展示与跳转应用声明的全部系统权限（后台保活 / 悬浮窗与存储 / 设备操控与 ADB / 常用权限）。
@Composable
fun PermissionsScreen(
    viewModel: PermissionsViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEnableCaptureClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val requestRuntime = rememberRuntimePermissionHandler(viewModel)
    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose {}
    }
    PermissionsScreenContent(
        uiState = uiState,
        onBack = onBack,
        onNotificationClick = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !uiState.snapshot.notificationAllowed) {
                requestRuntime(Manifest.permission.POST_NOTIFICATIONS, false)
            } else {
                viewModel.onOpenNotificationSettings()
            }
        },
        onPromotedNotificationClick = viewModel::onOpenPromotedNotificationSettings,
        onBatteryOptimizationClick = viewModel::onRequestBatteryOptimization,
        onAutoStartClick = { viewModel.onOpenAutoStartSettings() },
        onAssociatedStartClick = { viewModel.onOpenAssociatedStartSettings() },
        onOverlayClick = viewModel::onOpenOverlaySettings,
        onAllFilesClick = viewModel::onOpenAllFilesSettings,
        onAccessibilityClick = viewModel::onOpenAccessibilitySettings,
        onCaptureClick = onEnableCaptureClick,
        onAdbClick = viewModel::onAdbClick,
        onRootClick = viewModel::onRootClick,
        onSelectPrivilegeTier = viewModel::onSelectPrivilegeTier,
        onSelectDefaultTrack = viewModel::onSelectDefaultTrack,
        onCameraClick = { requestRuntime(Manifest.permission.CAMERA, uiState.snapshot.cameraGranted) },
        onRecordAudioClick = { requestRuntime(Manifest.permission.RECORD_AUDIO, uiState.snapshot.recordAudioGranted) },
        onLocationClick = {
            requestRuntime(Manifest.permission.ACCESS_COARSE_LOCATION, uiState.snapshot.locationGranted)
        },
    )
}

@Composable
private fun rememberRuntimePermissionHandler(
    viewModel: PermissionsViewModel,
): (permission: String, alreadyGranted: Boolean) -> Unit {
    var pending by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val requested = pending
        pending = null
        viewModel.refresh()
        if (!granted) {
            if (requested == Manifest.permission.POST_NOTIFICATIONS) {
                viewModel.onOpenNotificationSettings()
            } else {
                viewModel.onOpenAppDetailsSettings()
            }
        }
    }
    return { permission, alreadyGranted ->
        if (alreadyGranted) {
            if (permission == Manifest.permission.POST_NOTIFICATIONS) {
                viewModel.onOpenNotificationSettings()
            } else {
                viewModel.onOpenAppDetailsSettings()
            }
        } else {
            pending = permission
            launcher.launch(permission)
        }
    }
}

@Composable
private fun PermissionsScreenContent(
    uiState: PermissionsUiState,
    onBack: () -> Unit,
    onNotificationClick: () -> Unit,
    onPromotedNotificationClick: () -> Unit,
    onBatteryOptimizationClick: () -> Unit,
    onAutoStartClick: () -> Unit,
    onAssociatedStartClick: () -> Unit,
    onOverlayClick: () -> Unit,
    onAllFilesClick: () -> Unit,
    onAccessibilityClick: () -> Unit,
    onCaptureClick: () -> Unit,
    onAdbClick: () -> Unit,
    onRootClick: () -> Unit,
    onSelectPrivilegeTier: (AndroidPrivilegeTier) -> Unit,
    onSelectDefaultTrack: (AndroidPrivilegeTier) -> Unit,
    onCameraClick: () -> Unit,
    onRecordAudioClick: () -> Unit,
    onLocationClick: () -> Unit,
) {
    SettingsPage(
        title = stringResource(R.string.settings_permissions),
        onBack = onBack,
    ) {
        KeepAlivePermissionsGroup(
            snapshot = uiState.snapshot,
            onNotificationClick = onNotificationClick,
            onPromotedNotificationClick = onPromotedNotificationClick,
            onBatteryOptimizationClick = onBatteryOptimizationClick,
            onAutoStartClick = onAutoStartClick,
            onAssociatedStartClick = onAssociatedStartClick,
        )
        WindowStoragePermissionsGroup(
            snapshot = uiState.snapshot,
            onOverlayClick = onOverlayClick,
            onAllFilesClick = onAllFilesClick,
        )
        DeviceControlPermissionsGroup(
            uiState = uiState,
            onAccessibilityClick = onAccessibilityClick,
            onCaptureClick = onCaptureClick,
            onAdbClick = onAdbClick,
            onRootClick = onRootClick,
            onSelectPrivilegeTier = onSelectPrivilegeTier,
            onSelectDefaultTrack = onSelectDefaultTrack,
        )
        BasicRuntimePermissionsGroup(
            snapshot = uiState.snapshot,
            onCameraClick = onCameraClick,
            onRecordAudioClick = onRecordAudioClick,
            onLocationClick = onLocationClick,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun PermissionsScreenPreview() {
    MioTheme {
        PermissionsScreenContent(
            uiState = PermissionsUiState(
                snapshot = SystemPermissionSnapshot(
                    notificationAllowed = true,
                    promotedNotificationSupported = true,
                    promotedNotificationAllowed = true,
                    batteryOptimizationIgnored = true,
                    overlayGranted = false,
                    allFilesGranted = true,
                    cameraGranted = true,
                    recordAudioGranted = false,
                    locationGranted = false,
                    hasAssociatedStart = true,
                    autoStartPathHint = "设置 → 应用 → 应用自启动",
                    associatedStartPathHint = "设置 → 应用 → 关联启动",
                ),
                accessibilityEnabled = true,
                captureReady = false,
                adbState = MobileAdbState.UNAUTHORIZED,
                privilegeSupported = true,
                privilegeStatus = AndroidPrivilegeStatus(
                    configuredTier = AndroidPrivilegeTier.ROOT,
                    defaultShellTrack = AndroidPrivilegeTier.STANDARD,
                    effectiveTier = AndroidPrivilegeTier.ROOT,
                    suDetected = true,
                    rootAvailable = true,
                    rootProvider = "Magisk",
                    effectiveUid = 0,
                ),
            ),
            onBack = {},
            onNotificationClick = {},
            onPromotedNotificationClick = {},
            onBatteryOptimizationClick = {},
            onAutoStartClick = {},
            onAssociatedStartClick = {},
            onOverlayClick = {},
            onAllFilesClick = {},
            onAccessibilityClick = {},
            onCaptureClick = {},
            onAdbClick = {},
            onRootClick = {},
            onSelectPrivilegeTier = {},
            onSelectDefaultTrack = {},
            onCameraClick = {},
            onRecordAudioClick = {},
            onLocationClick = {},
        )
    }
}

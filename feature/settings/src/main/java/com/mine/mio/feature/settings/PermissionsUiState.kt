package com.mine.mio.feature.settings

import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot

// 全局权限页状态：由系统权限快照与设备操控状态合并而成。
data class PermissionsUiState(
    val snapshot: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val accessibilityEnabled: Boolean = false,
    val captureReady: Boolean = false,
    val adbState: MobileAdbState = MobileAdbState.UNAVAILABLE,
)

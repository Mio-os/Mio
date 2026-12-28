package com.mine.mio.feature.settings

import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.model.AndroidPrivilegeStatus

// 全局权限页状态：由系统权限快照、设备操控通道与 Android 三层特权状态合并而成。
data class PermissionsUiState(
    val snapshot: SystemPermissionSnapshot = SystemPermissionSnapshot(),
    val accessibilityEnabled: Boolean = false,
    val captureReady: Boolean = false,
    val adbState: MobileAdbState = MobileAdbState.UNAVAILABLE,
    val privilegeSupported: Boolean = false,
    val privilegeStatus: AndroidPrivilegeStatus = AndroidPrivilegeStatus(),
    val probingRoot: Boolean = false,
)

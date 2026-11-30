package com.mine.mio.core.assembly

import com.mine.mio.core.domain.repository.AutoStartJumpResult
import com.mine.mio.core.domain.repository.MobileAdbState
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.repository.SystemPermissionSnapshot
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

// 无头/桌面纯 JVM 节点的共享空实现桩：承接 Android 形态系统/保活/无障碍端口，避免各非 Android 节点重复定义。
object HeadlessMobileStatusRepository : MobileStatusRepository {
    override val accessibilityEnabled: Flow<Boolean> = flowOf(false)
    override val captureReady: Flow<Boolean> = flowOf(false)
    override val adbState: Flow<MobileAdbState> = flowOf(MobileAdbState.UNAVAILABLE)
    override fun requestAdbPermission() {}
    override suspend fun refresh() {}
}

object HeadlessSystemPermissionGateway : SystemPermissionGateway {
    override fun snapshot() = SystemPermissionSnapshot()
    override fun openNotificationSettings() {}
    override fun requestBatteryOptimization() {}
    override fun openAutoStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    override fun openAssociatedStartSettings() = AutoStartJumpResult.SYSTEM_SETTINGS_FALLBACK
    override fun openOverlaySettings() {}
    override fun openAllFilesSettings() {}
    override fun openAccessibilitySettings() {}
    override fun openShizukuApp() = false
    override fun openAppDetailsSettings() {}
}

object HeadlessKeepAliveControl : KeepAliveControl {
    override val daemonState: StateFlow<DaemonState> = MutableStateFlow(DaemonState(running = true))
    override fun isBatteryOptimizationIgnored() = true
    override fun requestIgnoreBatteryOptimization() {}
    override fun isNotificationAllowed() = false
    override fun openNotificationSettings() {}
    override fun openAutoStartSettings() {}
    override fun syncDaemonState() {}
}

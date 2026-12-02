package com.mine.mio.core.domain.tool

import kotlinx.coroutines.flow.StateFlow

// 后台保活前台服务实时态（供详情页直接观测，绝不静默吞错）。
data class DaemonState(
    val running: Boolean = false,
    val lastError: String? = null,
)

// Android 后台保活控制口（app/infra 实现，feature:tools 只通过本接口展示状态与跳转系统权限页）。
interface KeepAliveControl {
    val daemonState: StateFlow<DaemonState>
    fun isBatteryOptimizationIgnored(): Boolean
    fun requestIgnoreBatteryOptimization()
    fun isNotificationAllowed(): Boolean
    fun openNotificationSettings()
    fun openAutoStartSettings()
    fun isDaemonRunning(): Boolean = daemonState.value.running
    fun syncDaemonState()
}

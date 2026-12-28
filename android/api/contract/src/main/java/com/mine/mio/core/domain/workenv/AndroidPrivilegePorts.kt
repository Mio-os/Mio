package com.mine.mio.core.domain.workenv

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import kotlinx.coroutines.flow.StateFlow

// ADB（Shizuku UserService）单次命令执行结果（纯 JVM 契约，解耦 core:workenv-android 与 core:mobile）
data class AdbShellOutcome(
    val exitCode: Int,
    val output: String,
    val timedOut: Boolean = false,
)

// ADB（Shizuku）Shell 执行端口：实现位于 core:mobile（MobileAdb），消费方位于 core:workenv-android（AdbShellBackend）
interface AdbShellExecutor {
    val ready: Boolean
    val isRootUid: Boolean
    suspend fun exec(command: String, cwd: String? = null, timeoutMs: Long = 15_000L): AdbShellOutcome
}

// 统一特权 Shell 执行端口：由 core:workenv-android 实现，供 core:mobile 设备操控层免弹窗截屏与手势兜底消费
interface PrivilegedShellExecutor {
    fun effectiveTier(): AndroidPrivilegeTier
    suspend fun exec(command: String, timeoutMs: Long = 15_000L): AdbShellOutcome
    suspend fun execRawBytes(command: String, timeoutMs: Long = 15_000L): Pair<Int, ByteArray>
}

// Android 特权档位与全局默认执行轨仓库端口（设置页与 workenv 共用唯一真相）
interface AndroidPrivilegeRepository {
    val status: StateFlow<AndroidPrivilegeStatus>
    // 主动探测（执行 su 验证，适用于用户点击检测或授权）
    suspend fun refresh(): AndroidPrivilegeStatus
    // 被动刷新（用于页面恢复：已启用 Root 档时静默验证 su，低档位仅做零弹窗静态检查）
    suspend fun refreshPassive(): AndroidPrivilegeStatus = refresh()
    suspend fun setConfiguredTier(tier: AndroidPrivilegeTier): AndroidPrivilegeStatus
    suspend fun setDefaultShellTrack(track: AndroidPrivilegeTier): AndroidPrivilegeStatus
}

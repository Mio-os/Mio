package com.mine.minechat.core.domain.repository

import kotlinx.coroutines.flow.Flow

// ADB（Shizuku）通道状态：UNAVAILABLE = 未装 Shizuku 或未启动；UNAUTHORIZED = 已启动未授权；READY = 已就绪
enum class MobileAdbState { UNAVAILABLE, UNAUTHORIZED, READY }

// 无障碍状态口（Mobile use）：enabled 流 = 服务生命周期 + 系统设置双源合并；
// refresh = 设置页进入时从系统设置重查（兜底「已启用但服务尚未连上」的窗口期）。
// captureReady = 视觉通道（MediaProjection 截图服务）在跑——M2 起。
// adbState / requestAdbPermission = ADB（Shizuku）通道——M3 起；授权启动由 Shizuku 应用弹页，
// feature 侧只经本口发起（不依赖实现模块，同 enabled/captureReady 的口径）。
// 实现在 core:mobile（MobileStatusRepositoryImpl）；唯一消费方 = feature:tools Mobile use 设置页。
interface MobileStatusRepository {
    val accessibilityEnabled: Flow<Boolean>
    val captureReady: Flow<Boolean>
    val adbState: Flow<MobileAdbState>
    fun requestAdbPermission()
    suspend fun refresh()
}

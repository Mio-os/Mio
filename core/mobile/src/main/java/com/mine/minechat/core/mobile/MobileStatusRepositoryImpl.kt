package com.mine.minechat.core.mobile

import com.mine.minechat.core.domain.repository.MobileAdbState
import com.mine.minechat.core.domain.repository.MobileStatusRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

// 无障碍状态口实现：enabled 流 = 桥（服务生命周期驱动）；captureReady 流 = 视觉通道单例；
// adbState = Shizuku 通道三态；refresh = 系统设置重查 + ADB 状态重查（IO）。
class MobileStatusRepositoryImpl(
    private val bridge: MobileBridge,
    private val capture: MobileCapture,
    private val adb: MobileAdb,
) : MobileStatusRepository {

    override val accessibilityEnabled: Flow<Boolean> = bridge.enabled

    override val captureReady: Flow<Boolean> = capture.ready

    override val adbState: Flow<MobileAdbState> = adb.state

    override fun requestAdbPermission() = adb.requestPermission()

    override suspend fun refresh() = withContext(Dispatchers.IO) {
        bridge.refreshEnabledFromSettings()
        adb.refreshState()
    }
}

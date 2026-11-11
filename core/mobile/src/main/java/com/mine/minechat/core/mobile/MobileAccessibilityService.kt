package com.mine.minechat.core.mobile

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

// 无障碍服务薄壳（manifest 声明住本模块库 manifest，merger 并入 app）：
// 系统创建/绑定；一切逻辑转发 MobileBridge（Koin single），服务本身零业务。
class MobileAccessibilityService : AccessibilityService(), KoinComponent {

    private val bridge by inject<MobileBridge>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        bridge.onServiceConnected(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        bridge.onEvent(event)
    }

    override fun onInterrupt() {
        // feedbackGeneric 无反馈通道可打断，空实现
    }

    override fun onDestroy() {
        // 用户在系统设置关闭服务 = 解绑 → 销毁，桥同步清空（onDestroy 必到，不另挂 onUnbind）
        bridge.onServiceDisconnected()
        super.onDestroy()
    }
}

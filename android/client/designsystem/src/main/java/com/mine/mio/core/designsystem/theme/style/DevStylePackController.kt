package com.mine.mio.core.designsystem.theme.style

import kotlinx.coroutines.flow.StateFlow

/**
 * Debug 试金石风格包抽象控制器：
 * 由 `:client:stylepacks` 在 `debug` 源集提供真实现、`release` 源集提供物理 0 字节空壳，
 * 并在宿主 `:app` 绑定给设置调试页消费，避免业务层直导任何 `packs/debug` 类。
 */
interface DevStylePackController {
    val isAvailable: Boolean
    val enabled: StateFlow<Boolean>
    fun setEnabled(enable: Boolean)
    fun resetForTest() {
        setEnabled(false)
    }
}

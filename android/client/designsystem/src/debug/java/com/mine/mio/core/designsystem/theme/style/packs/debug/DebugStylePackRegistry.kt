package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Debug 变体专属极端试金石风格包注册控制中心（Release 变体由同名空壳替代，零字节编入发行包）。
 */
object DebugStylePackRegistry {
    const val isAvailable: Boolean = true

    val touchstoneIds: Set<String> = setOf(DevBrutalistPack.id, DevEinkPack.id)

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(enable: Boolean) {
        synchronized(this) {
            if (enable) {
                StylePackRegistry.register(DevBrutalistPack)
                StylePackRegistry.register(DevEinkPack)
                _enabled.value = true
            } else {
                StylePackRegistry.unregister(DevBrutalistPack.id)
                StylePackRegistry.unregister(DevEinkPack.id)
                _enabled.value = false
            }
        }
    }
}

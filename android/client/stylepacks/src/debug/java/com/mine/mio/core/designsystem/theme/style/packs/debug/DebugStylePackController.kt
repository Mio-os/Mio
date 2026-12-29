package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.StylePackRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Debug 变体专属极端试金石风格包控制器（Release 变体由 [ReleaseDevStylePackController] 零字节隔离替代）。
 */
object DebugStylePackController : DevStylePackController {
    override val isAvailable: Boolean = true

    val touchstoneIds: Set<String> = setOf(DevBrutalistPack.id, DevEinkPack.id)

    private val _enabled = MutableStateFlow(false)
    override val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    override fun setEnabled(enable: Boolean) {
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

    override fun resetForTest() {
        synchronized(this) {
            StylePackRegistry.unregister(DevBrutalistPack.id)
            StylePackRegistry.unregister(DevEinkPack.id)
            _enabled.value = false
        }
    }
}

fun createDevStylePackController(): DevStylePackController = DebugStylePackController

package com.mine.mio.core.designsystem.theme.style.packs.debug

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Release 变体空壳实现：不注册任何开发态调试风格包，保证发行包物理零字节隔离。
 */
object DebugStylePackRegistry {
    const val isAvailable: Boolean = false

    val touchstoneIds: Set<String> = emptySet()

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(@Suppress("UNUSED_PARAMETER") enable: Boolean) = Unit
}

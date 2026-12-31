package com.mine.mio.core.designsystem.theme.style.packs.debug

import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Release 变体空壳实现：不注册任何开发态试金石风格包，保证发行包物理零字节隔离。
 */
object ReleaseDevStylePackController : DevStylePackController {
    override val isAvailable: Boolean = false

    val touchstoneIds: Set<String> = emptySet()

    private val _enabled = MutableStateFlow(false)
    override val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    override fun setEnabled(@Suppress("UNUSED_PARAMETER") enable: Boolean) = Unit

    override fun resetForTest() = Unit
}

fun createDevStylePackController(): DevStylePackController = ReleaseDevStylePackController

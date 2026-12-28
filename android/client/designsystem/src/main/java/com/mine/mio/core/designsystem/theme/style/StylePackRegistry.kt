package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.EffectSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 开放式 `StylePack` 唯一注册与解析中心：
 * - 内置 4 套风格包（严格按 2×2 顺序：Mio 原风 / 纯新拟态 / 液态玻璃 / Material 3 Expressive），默认 `mio_floating`；
 * - 支持运行期动态 `register` / `unregister` 并通过 [revision] 向 Compose 发出响应式更新通知；
 * - 未知或已下线 ID（如历史 `mio_classic`）安全回落至 `mio_floating`。
 */
object StylePackRegistry {
    const val ID_FLOATING: String = EffectSettings.FLOATING_STYLE_KIT_ID
    const val ID_NEUMORPHISM: String = EffectSettings.NEUMORPHISM_STYLE_KIT_ID
    const val ID_LIQUID_GLASS: String = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID
    const val ID_M3E: String = EffectSettings.M3E_STYLE_KIT_ID
    const val DEFAULT_ID: String = ID_FLOATING

    val Original: StylePack = MioOriginalPack
    val Floating: StylePack get() = Original
    val Neumorphism: StylePack = NeumorphismPack
    val LiquidGlass: StylePack = LiquidGlassPack
    val M3e: StylePack = M3ePack
    val Default: StylePack = Original

    val builtIn: List<StylePack> = listOf(Original, Neumorphism, LiquidGlass, M3e)

    private val builtInById: Map<String, StylePack> = builtIn.associateBy { it.id }
    private val customRegistry = LinkedHashMap<String, StylePack>()
    private val _revision = MutableStateFlow(0)

    /** 动态注册/注销版本号：Compose 宿主与设置页订阅此流即可在热插拔风格包时实时响应。 */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun register(pack: StylePack) {
        val normalizedId = pack.id.trim()
        require(normalizedId.isNotEmpty()) { "StylePack id must not be blank" }
        require(pack.id == normalizedId) {
            "StylePack id must not contain leading or trailing whitespace: '${pack.id}'"
        }
        require(normalizedId != EffectSettings.LEGACY_CLASSIC_STYLE_KIT_ID) {
            "Cannot register reserved legacy StylePack id: $normalizedId"
        }
        require(normalizedId !in builtInById) { "Cannot override built-in StylePack id: $normalizedId" }
        val changed = synchronized(customRegistry) {
            val previous = customRegistry.put(normalizedId, pack)
            previous != pack
        }
        if (changed) {
            _revision.update { it + 1 }
        }
    }

    fun unregister(id: String): Boolean {
        val normalizedId = id.trim()
        if (normalizedId.isEmpty() || normalizedId in builtInById) return false
        val removed = synchronized(customRegistry) {
            customRegistry.remove(normalizedId) != null
        }
        if (removed) {
            _revision.update { it + 1 }
        }
        return removed
    }

    fun allVisible(includeDebug: Boolean = false): List<StylePack> {
        val merged = ArrayList<StylePack>(builtIn.size + 4)
        for (pack in builtIn) {
            if (includeDebug || !pack.isDebugOnly) merged.add(pack)
        }
        synchronized(customRegistry) {
            for (pack in customRegistry.values) {
                if (includeDebug || !pack.isDebugOnly) merged.add(pack)
            }
        }
        return merged
    }

    fun resolve(id: String = DEFAULT_ID): StylePack {
        val normalizedId = EffectSettings.normalizeStyleKitId(id)
        builtInById[normalizedId]?.let { return it }
        synchronized(customRegistry) {
            customRegistry[normalizedId]?.let { return it }
        }
        return Default
    }
}

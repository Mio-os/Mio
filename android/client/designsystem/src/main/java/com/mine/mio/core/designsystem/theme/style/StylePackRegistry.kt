package com.mine.mio.core.designsystem.theme.style

import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.EffectSettings

/**
 * 开放式 `StylePack` 唯一注册与解析中心：
 * - 内置 4 套风格包（严格按 2×2 顺序：Mio 原风 / 纯新拟态 / 液态玻璃 / Material 3 Expressive），默认 `mio_floating`；
 * - 支持运行期动态 `register` / `unregister`（供单测与 Debug 试金石包复用），`allVisible(includeDebug)` 按需过滤调试包；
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

    fun register(pack: StylePack) {
        val normalizedId = pack.id.trim()
        require(normalizedId.isNotEmpty()) { "StylePack id must not be blank" }
        require(normalizedId !in builtInById) { "Cannot override built-in StylePack id: $normalizedId" }
        synchronized(customRegistry) {
            customRegistry[normalizedId] = pack
        }
    }

    fun unregister(id: String): Boolean {
        val normalizedId = id.trim()
        if (normalizedId.isEmpty() || normalizedId in builtInById) return false
        return synchronized(customRegistry) {
            customRegistry.remove(normalizedId) != null
        }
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

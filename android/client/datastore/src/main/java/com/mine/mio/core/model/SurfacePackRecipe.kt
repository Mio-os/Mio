package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * 跨端同构表面材质基底类型（与 Desktop `SurfaceBaseKind` 一一对应）：
 * 每个枚举项直接携带声明式光学能力位，消除引擎与业务层散落的 `if (baseKind == ...)` 硬编码特判。
 */
@Serializable
enum class SurfaceBaseKind(
    /** 是否支持采样背景模糊通道（`blurPx`）。 */
    val supportsBlur: Boolean,
    /** 是否支持叠加离线平铺颗粒噪点通道（`grainOpacity`）。 */
    val supportsGrain: Boolean,
    /** 是否锁定 100% 不透明一体母板基底。 */
    val locksFullOpacity: Boolean,
    /** 是否要求渲染层非破坏性暂挂壁纸展示。 */
    val suspendsWallpaper: Boolean,
    /** 悬浮导航轨是否启用无色光学水晶折射透镜（仅液态玻璃为真，常规磨砂玻璃不误入透镜折射）。 */
    val usesChromaticNavLens: Boolean,
) {
    Solid(
        supportsBlur = false,
        supportsGrain = false,
        locksFullOpacity = false,
        suspendsWallpaper = false,
        usesChromaticNavLens = false,
    ),
    Grain(
        supportsBlur = false,
        supportsGrain = true,
        locksFullOpacity = false,
        suspendsWallpaper = false,
        usesChromaticNavLens = false,
    ),
    Glass(
        supportsBlur = true,
        supportsGrain = false,
        locksFullOpacity = false,
        suspendsWallpaper = false,
        usesChromaticNavLens = false,
    ),
    Monolith(
        supportsBlur = false,
        supportsGrain = false,
        locksFullOpacity = true,
        suspendsWallpaper = true,
        usesChromaticNavLens = false,
    ),
    LiquidGlass(
        supportsBlur = true,
        supportsGrain = false,
        locksFullOpacity = false,
        suspendsWallpaper = false,
        usesChromaticNavLens = true,
    ),
    Tonal(
        supportsBlur = false,
        supportsGrain = false,
        locksFullOpacity = true,
        suspendsWallpaper = false,
        usesChromaticNavLens = false,
    ),
}

/**
 * 跨端同构标准材质包配方（与 Desktop `SurfacePackRecipe` 字段一一对应）：
 * 内置 6 包（纯色 clean / 质感 grain / 玻璃 glass / 一体压模 neumorphism / 液态玻璃 liquid_glass / 色调层级 tonal）
 * 与用户自定义包共享完全同一份数据结构与编译管线，双端默认选中项均为 glass（对齐 mio_floating）。
 */
@Serializable
data class SurfacePackRecipe(
    val id: String = "",
    val name: String = "",
    val baseKind: SurfaceBaseKind = SurfaceBaseKind.Grain,
    /** 表面主体不透明度（0.45 ~ 1.0） */
    val opacity: Float = 1f,
    /** 高斯模糊半径（dp，4 ~ 32；随 `baseKind.supportsBlur` 声明式启用） */
    val blurPx: Float = 0f,
    /** 纸纹颗粒噪点强度（0.05 ~ 0.40；随 `baseKind.supportsGrain` 声明式启用） */
    val grainOpacity: Float = 0.2f,
    /** 发丝描边强度（0 ~ 1.0；0 = 无描边） */
    val borderOpacity: Float = 1f,
    /** 出厂内置包标记（内置包不可删除，可一键复制改版） */
    val builtIn: Boolean = false,
) {
    /** 入口归一校验：按 `baseKind` 声明的能力位将配方参数钳位至安全可读区间，零具体基底名分支。 */
    fun normalized(fallbackId: String = id): SurfacePackRecipe {
        val cleanId = id.trim().ifEmpty { fallbackId }
        val cleanName = name.trim().ifEmpty { "自定义材质" }
        val clampedOpacity = if (baseKind.locksFullOpacity) {
            1f
        } else {
            ((opacity.coerceIn(0.45f, 1f) * 100f).roundToInt()) / 100f
        }
        val clampedBlur = if (baseKind.supportsBlur) {
            blurPx.coerceIn(4f, 32f).roundToInt().toFloat()
        } else {
            0f
        }
        val clampedGrain = if (baseKind.supportsGrain) {
            ((grainOpacity.coerceIn(0.05f, 0.40f) * 100f).roundToInt()) / 100f
        } else {
            0f
        }
        val clampedBorder = ((borderOpacity.coerceIn(0f, 1f) * 100f).roundToInt()) / 100f
        return copy(
            id = cleanId,
            name = cleanName,
            opacity = clampedOpacity,
            blurPx = clampedBlur,
            grainOpacity = clampedGrain,
            borderOpacity = clampedBorder,
        )
    }

    /** 比较两份材质配方的光学参数是否等价（用于判断当前 UI 风格材质是否偏离出厂默认）。 */
    fun isOpticallyEqual(other: SurfacePackRecipe): Boolean =
        baseKind == other.baseKind &&
            kotlin.math.abs(opacity - other.opacity) <= 0.001f &&
            kotlin.math.abs(blurPx - other.blurPx) <= 0.5f &&
            kotlin.math.abs(grainOpacity - other.grainOpacity) <= 0.001f &&
            kotlin.math.abs(borderOpacity - other.borderOpacity) <= 0.001f
}

object SurfacePackRecipes {
    const val ID_CLEAN = "clean"
    const val ID_GRAIN = "grain"
    const val ID_GLASS = "glass"
    const val ID_NEUMORPHISM = "neumorphism"
    const val ID_LIQUID_GLASS = "liquid_glass"
    const val ID_TONAL = "tonal"

    /** 双端出厂默认均选中玻璃（glass）内置包，对齐默认风格 `mio_floating`。 */
    const val DEFAULT_ID = ID_GLASS

    val Clean = SurfacePackRecipe(
        id = ID_CLEAN,
        name = "纯色",
        baseKind = SurfaceBaseKind.Solid,
        opacity = 1f,
        blurPx = 0f,
        grainOpacity = 0f,
        borderOpacity = 0f,
        builtIn = true,
    )

    val Grain = SurfacePackRecipe(
        id = ID_GRAIN,
        name = "质感",
        baseKind = SurfaceBaseKind.Grain,
        opacity = 1f,
        blurPx = 0f,
        grainOpacity = 0.2f,
        borderOpacity = 1f,
        builtIn = true,
    )

    val Glass = SurfacePackRecipe(
        id = ID_GLASS,
        name = "玻璃",
        baseKind = SurfaceBaseKind.Glass,
        opacity = 0.6f,
        blurPx = 16f,
        grainOpacity = 0f,
        borderOpacity = 1f,
        builtIn = true,
    )

    val Neumorphism = SurfacePackRecipe(
        id = ID_NEUMORPHISM,
        name = "一体压模",
        baseKind = SurfaceBaseKind.Monolith,
        opacity = 1f,
        blurPx = 0f,
        grainOpacity = 0f,
        borderOpacity = 1f,
        builtIn = true,
    )

    val LiquidGlass = SurfacePackRecipe(
        id = ID_LIQUID_GLASS,
        name = "液态玻璃",
        baseKind = SurfaceBaseKind.LiquidGlass,
        opacity = 0.68f,
        blurPx = 22f,
        grainOpacity = 0f,
        borderOpacity = 1f,
        builtIn = true,
    )

    val Tonal = SurfacePackRecipe(
        id = ID_TONAL,
        name = "色调层级",
        baseKind = SurfaceBaseKind.Tonal,
        opacity = 1f,
        blurPx = 0f,
        grainOpacity = 0f,
        borderOpacity = 0f,
        builtIn = true,
    )

    val builtIn: List<SurfacePackRecipe> = listOf(Clean, Grain, Glass, Neumorphism, LiquidGlass, Tonal)
    private val builtInById: Map<String, SurfacePackRecipe> = builtIn.associateBy { it.id }

    /** 声明式风格默认表面映射表（支持动态注册新风格默认预设 ID，零 `when (styleKitId)` 硬编码）。 */
    private val defaultPresetByStyleKit: MutableMap<String, String> = linkedMapOf(
        EffectSettings.DEFAULT_STYLE_KIT_ID to ID_GLASS,
        EffectSettings.NEUMORPHISM_STYLE_KIT_ID to ID_NEUMORPHISM,
        EffectSettings.LIQUID_GLASS_STYLE_KIT_ID to ID_LIQUID_GLASS,
        EffectSettings.M3E_STYLE_KIT_ID to ID_TONAL,
    )

    fun registerStyleKitDefaultPreset(styleKitId: String, defaultPresetId: String) {
        if (styleKitId.isNotBlank() && defaultPresetId.isNotBlank()) {
            synchronized(defaultPresetByStyleKit) {
                defaultPresetByStyleKit[styleKitId] = defaultPresetId
            }
        }
    }

    fun isBuiltIn(id: String): Boolean = id in builtInById

    /** 按 UI 风格声明的 `defaultPresetId`（或已登记映射）返回出厂默认表面材质。 */
    fun defaultForStyleKit(
        styleKitId: String,
        declaredDefaultPresetId: String? = null,
    ): SurfacePackRecipe {
        val normalizedKitId = EffectSettings.normalizeStyleKitId(styleKitId)
        val targetId = declaredDefaultPresetId?.takeIf(String::isNotBlank)
            ?: synchronized(defaultPresetByStyleKit) { defaultPresetByStyleKit[normalizedKitId] }
            ?: DEFAULT_ID
        return builtInById[targetId] ?: Glass
    }

    fun resolve(
        packId: String,
        customPacks: List<SurfacePackRecipe> = emptyList(),
    ): SurfacePackRecipe {
        builtInById[packId]?.let { return it }
        customPacks.firstOrNull { it.id == packId }?.let {
            return it.copy(builtIn = false).normalized()
        }
        return Glass
    }
}

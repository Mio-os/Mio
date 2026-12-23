package com.mine.mio.core.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * 跨端同构表面材质基底类型（与 Desktop `SurfaceBaseKind` 一一对应）。
 */
@Serializable
enum class SurfaceBaseKind {
    Solid,
    Grain,
    Glass,
    Monolith,
    LiquidGlass,
}

/**
 * 跨端同构标准材质包配方（与 Desktop `SurfacePackRecipe` 字段一一对应）：
 * 内置 5 包（纯色 clean / 质感 grain / 玻璃 glass / 一体压模 neumorphism / 液态玻璃 liquid_glass）与用户自定义包共享完全同一份数据结构与编译管线，
 * 区别仅在于出厂默认参数与默认选中项（PC 端默认 glass，Android 端默认 grain）。
 */
@Serializable
data class SurfacePackRecipe(
    val id: String = "",
    val name: String = "",
    val baseKind: SurfaceBaseKind = SurfaceBaseKind.Grain,
    /** 表面主体不透明度（0.45 ~ 1.0） */
    val opacity: Float = 1f,
    /** 高斯模糊半径（dp，4 ~ 32；仅 baseKind == Glass 或 LiquidGlass 生效） */
    val blurPx: Float = 0f,
    /** 纸纹颗粒噪点强度（0.05 ~ 0.40；仅 baseKind == Grain 生效） */
    val grainOpacity: Float = 0.2f,
    /** 发丝描边强度（0 ~ 1.0；0 = 无描边） */
    val borderOpacity: Float = 1f,
    /** 出厂内置包标记（内置包不可删除，可一键复制改版） */
    val builtIn: Boolean = false,
) {
    /** 入口归一校验：将配方参数钳位至安全可读区间，并按基底类型归零无效光学通道。 */
    fun normalized(fallbackId: String = id): SurfacePackRecipe {
        val cleanId = id.trim().ifEmpty { fallbackId }
        val cleanName = name.trim().ifEmpty { "自定义材质" }
        val clampedOpacity = if (baseKind == SurfaceBaseKind.Monolith) {
            1f
        } else {
            ((opacity.coerceIn(0.45f, 1f) * 100f).roundToInt()) / 100f
        }
        val supportsBlur = baseKind == SurfaceBaseKind.Glass || baseKind == SurfaceBaseKind.LiquidGlass
        val clampedBlur = if (supportsBlur) {
            blurPx.coerceIn(4f, 32f).roundToInt().toFloat()
        } else {
            0f
        }
        val clampedGrain = if (baseKind == SurfaceBaseKind.Grain) {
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

    /** Android 出厂默认选中质感（细颗粒）内置包；PC 端默认选中毛玻璃，双端共用同一套标准包契约。 */
    const val DEFAULT_ID = ID_GRAIN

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

    val builtIn: List<SurfacePackRecipe> = listOf(Clean, Grain, Glass, Neumorphism, LiquidGlass)

    fun isBuiltIn(id: String): Boolean =
        id == ID_CLEAN || id == ID_GRAIN || id == ID_GLASS || id == ID_NEUMORPHISM || id == ID_LIQUID_GLASS

    /** 按 UI 风格返回出厂默认表面材质（经典简洁默认质感，沉浸悬浮默认玻璃，纯新拟态默认一体压模，液态玻璃默认液态玻璃）。 */
    fun defaultForStyleKit(styleKitId: String): SurfacePackRecipe = when (styleKitId) {
        EffectSettings.FLOATING_STYLE_KIT_ID -> Glass
        EffectSettings.NEUMORPHISM_STYLE_KIT_ID -> Neumorphism
        EffectSettings.LIQUID_GLASS_STYLE_KIT_ID -> LiquidGlass
        else -> Grain
    }

    fun resolve(
        packId: String,
        customPacks: List<SurfacePackRecipe> = emptyList(),
    ): SurfacePackRecipe {
        builtIn.firstOrNull { it.id == packId }?.let { return it }
        customPacks.firstOrNull { it.id == packId }?.let {
            return it.copy(builtIn = false).normalized()
        }
        return Grain
    }
}

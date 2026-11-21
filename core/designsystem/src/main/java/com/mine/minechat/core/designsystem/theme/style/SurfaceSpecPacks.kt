package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.GlassTintAlpha

// 表面槽位（冻结契约 13 槽，语义与旧 SurfaceStylePack 一致；D17：槽位只在用户点名覆盖时才新增寻址名）
enum class SurfaceSlot {
    AssistantBubble, UserBubble, Composer, Thinking, Summary, CodeBlock, Details, ImageBlock,
    SnackbarSuccess, SnackbarError, BottomBar, FoldedBox, FoldedBoxDialog,
}

// 槽位 → 材质说明书整包（配置态纯数据；两内置包全 13 槽在册）
@Immutable
data class SurfaceSpecPack(val slots: Map<SurfaceSlot, SurfaceSpec>) {
    operator fun get(slot: SurfaceSlot): SurfaceSpec = requireNotNull(slots[slot]) { "材质槽位未登记: $slot" }
}

// 配方常量（与旧 SurfacePacks 逐值对齐：块面 16dp / 输入框 12dp / 发丝 1dp / 颗粒 0.2）
private const val BlockBlur = 16f
private const val ComposerBlur = 12f
private const val HairlineWidth = 1f
private const val GrainAlpha = 0.2f

private fun hairline() = StrokeSpec(HairlineWidth, ColorSpec.GlassBorder)

// 玻璃槽配方：无填充 + Glass 效果（tint 即主题槽位色）+ 发丝描边
private fun glassSpec(tint: ColorSpec, blur: Float) = SurfaceSpec(
    fill = FillSpec.None,
    effects = listOf(EffectSpec.Glass(blur, tint)),
    stroke = hairline(),
)

// 颗粒槽配方：混色底（背景 × tint 按 GlassTintAlpha 调和）+ Grain 效果 + 发丝描边
private fun solidSpec(tint: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(
        ColorSpec.Blend(ColorSpec.Scheme(SchemeColorSlot.Background), tint, GlassTintAlpha),
    ),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = hairline(),
)

// 语义提示条槽（两包同配）：ExtendColors 档1 底 + 档2 同系描边 + 3dp 投影
private fun snackbarSpec(bg: ColorSpec, border: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(bg),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = StrokeSpec(Dimens.snackbarGlassBorderWidth.value, border),
    elevationDp = Dimens.snackbarElevation.value,
)

// 悬浮底栏槽（两包同配）：surfaceContainer 实底不调和（保深一档分层）+ 颗粒 + 发丝
private fun barSpec() = SurfaceSpec(
    fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = hairline(),
)

// 盒子弹窗外壳槽（两包同配恒颗粒）：MineSolid 同款调和底
private fun dialogSpec() = SurfaceSpec(
    fill = FillSpec.Solid(
        ColorSpec.Blend(
            ColorSpec.Scheme(SchemeColorSlot.Background),
            ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
            GlassTintAlpha,
        ),
    ),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = hairline(),
)

// 毛玻璃风格包（现状收编）：tint 叠色 + 库内建噪点 + 发丝描边，全槽零投影
fun mineGlassSpecs(): SurfaceSpecPack = SurfaceSpecPack(
    mapOf(
        SurfaceSlot.AssistantBubble to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), BlockBlur),
        SurfaceSlot.UserBubble to glassSpec(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer), BlockBlur),
        SurfaceSlot.Composer to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow), ComposerBlur),
        SurfaceSlot.Thinking to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), BlockBlur),
        SurfaceSlot.Summary to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow), BlockBlur),
        SurfaceSlot.CodeBlock to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer), BlockBlur),
        SurfaceSlot.Details to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer), BlockBlur),
        SurfaceSlot.ImageBlock to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer), BlockBlur),
        SurfaceSlot.SnackbarSuccess to snackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Green1), ColorSpec.Extend(ExtendColorSlot.Green2),
        ),
        SurfaceSlot.SnackbarError to snackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Red1), ColorSpec.Extend(ExtendColorSlot.Red2),
        ),
        SurfaceSlot.BottomBar to barSpec(),
        SurfaceSlot.FoldedBox to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), BlockBlur),
        SurfaceSlot.FoldedBoxDialog to dialogSpec(),
    ),
)

// 纯色质感风格包（复刻毛玻璃在纯色背景下的观感）：混色底 + 磨砂颗粒 + 发丝描边
fun mineSolidSpecs(): SurfaceSpecPack = SurfaceSpecPack(
    mapOf(
        SurfaceSlot.AssistantBubble to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.UserBubble to solidSpec(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)),
        SurfaceSlot.Composer to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.Thinking to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.Summary to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.CodeBlock to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.Details to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.ImageBlock to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.SnackbarSuccess to snackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Green1), ColorSpec.Extend(ExtendColorSlot.Green2),
        ),
        SurfaceSlot.SnackbarError to snackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Red1), ColorSpec.Extend(ExtendColorSlot.Red2),
        ),
        SurfaceSlot.BottomBar to barSpec(),
        SurfaceSlot.FoldedBox to solidSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.FoldedBoxDialog to dialogSpec(),
    ),
)

// 风格选择唯一口：玻璃开关开且采样源在位 → 玻璃包，否则颗粒包
fun surfaceSpecPack(useGlass: Boolean): SurfaceSpecPack = if (useGlass) mineGlassSpecs() else mineSolidSpecs()

package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.runtime.Immutable
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.GlassTintAlpha
import com.mine.minechat.core.model.SurfaceStyleMode

// 表面槽位（冻结契约 13 槽）
enum class SurfaceSlot {
    AssistantBubble, UserBubble, Composer, Thinking, Summary, CodeBlock, Details, ImageBlock,
    SnackbarSuccess, SnackbarError, BottomBar, FoldedBox, FoldedBoxDialog,
}

// 槽位 → 材质说明书整包（配置态纯数据；三内置包全 13 槽在册）
@Immutable
data class SurfaceSpecPack(val slots: Map<SurfaceSlot, SurfaceSpec>) {
    operator fun get(slot: SurfaceSlot): SurfaceSpec = requireNotNull(slots[slot]) { "材质槽位未登记: $slot" }
}

// 配方常量：块面 16dp / 输入框 12dp / 发丝 1dp / 颗粒 0.2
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

// 质感槽配方：混色底（背景 × tint 按 GlassTintAlpha 调和）+ Grain 颗粒 + 发丝描边
private fun textureSpec(tint: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(
        ColorSpec.Blend(ColorSpec.Scheme(SchemeColorSlot.Background), tint, GlassTintAlpha),
    ),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = hairline(),
)

// 纯色槽配方：混色底，无颗粒、无描边
private fun plainSpec(tint: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(
        ColorSpec.Blend(ColorSpec.Scheme(SchemeColorSlot.Background), tint, GlassTintAlpha),
    ),
)

// 语义提示条槽（质感 / 玻璃）：ExtendColors 档1 底 + 颗粒 + 档2 同系描边 + 3dp 投影
private fun textureSnackbarSpec(bg: ColorSpec, border: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(bg),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = StrokeSpec(Dimens.snackbarGlassBorderWidth.value, border),
    elevationDp = Dimens.snackbarElevation.value,
)

// 语义提示条槽（纯色）：ExtendColors 档1 纯底 + 3dp 投影（无颗粒无描边）
private fun plainSnackbarSpec(bg: ColorSpec) = SurfaceSpec(
    fill = FillSpec.Solid(bg),
    elevationDp = Dimens.snackbarElevation.value,
)

// 悬浮导航/胶囊槽（质感）：surfaceContainer 实底 + 颗粒 + 发丝描边
private fun textureBarSpec() = SurfaceSpec(
    fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
    effects = listOf(EffectSpec.Grain(GrainAlpha, GrainTextures.softNoise)),
    stroke = hairline(),
)

// 悬浮导航/胶囊槽（纯色）：surfaceContainerHigh 干净纯底（无颗粒无描边）
private fun plainBarSpec() = SurfaceSpec(
    fill = FillSpec.Solid(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
)

// 盒子弹窗外壳槽（质感）：调和底 + 颗粒 + 发丝描边
private fun textureDialogSpec() = SurfaceSpec(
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

// 盒子弹窗外壳槽（纯色）：调和底，无颗粒无描边
private fun plainDialogSpec() = SurfaceSpec(
    fill = FillSpec.Solid(
        ColorSpec.Blend(
            ColorSpec.Scheme(SchemeColorSlot.Background),
            ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh),
            GlassTintAlpha,
        ),
    ),
)

// 纯色风格包：干净纯底，零颗粒零描边
fun minePlainSpecs(): SurfaceSpecPack = SurfaceSpecPack(
    mapOf(
        SurfaceSlot.AssistantBubble to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.UserBubble to plainSpec(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)),
        SurfaceSlot.Composer to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.Thinking to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.Summary to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.CodeBlock to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.Details to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.ImageBlock to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.SnackbarSuccess to plainSnackbarSpec(ColorSpec.Extend(ExtendColorSlot.Green1)),
        SurfaceSlot.SnackbarError to plainSnackbarSpec(ColorSpec.Extend(ExtendColorSlot.Red1)),
        SurfaceSlot.BottomBar to plainBarSpec(),
        SurfaceSlot.FoldedBox to plainSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.FoldedBoxDialog to plainDialogSpec(),
    ),
)

// 质感风格包：混色底 + 磨砂噪点颗粒 + 发丝描边
fun mineTextureSpecs(): SurfaceSpecPack = SurfaceSpecPack(
    mapOf(
        SurfaceSlot.AssistantBubble to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.UserBubble to textureSpec(ColorSpec.Scheme(SchemeColorSlot.PrimaryContainer)),
        SurfaceSlot.Composer to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.Thinking to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.Summary to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerLow)),
        SurfaceSlot.CodeBlock to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.Details to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.ImageBlock to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainer)),
        SurfaceSlot.SnackbarSuccess to textureSnackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Green1), ColorSpec.Extend(ExtendColorSlot.Green2),
        ),
        SurfaceSlot.SnackbarError to textureSnackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Red1), ColorSpec.Extend(ExtendColorSlot.Red2),
        ),
        SurfaceSlot.BottomBar to textureBarSpec(),
        SurfaceSlot.FoldedBox to textureSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh)),
        SurfaceSlot.FoldedBoxDialog to textureDialogSpec(),
    ),
)

// 毛玻璃风格包：tint 叠色 + 库内建噪点 + 发丝描边，全槽零投影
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
        SurfaceSlot.SnackbarSuccess to textureSnackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Green1), ColorSpec.Extend(ExtendColorSlot.Green2),
        ),
        SurfaceSlot.SnackbarError to textureSnackbarSpec(
            ColorSpec.Extend(ExtendColorSlot.Red1), ColorSpec.Extend(ExtendColorSlot.Red2),
        ),
        SurfaceSlot.BottomBar to textureBarSpec(),
        SurfaceSlot.FoldedBox to glassSpec(ColorSpec.Scheme(SchemeColorSlot.SurfaceContainerHigh), BlockBlur),
        SurfaceSlot.FoldedBoxDialog to textureDialogSpec(),
    ),
)

// 三档风格选择唯一口
fun surfaceSpecPack(mode: SurfaceStyleMode): SurfaceSpecPack = when (mode) {
    SurfaceStyleMode.Plain -> minePlainSpecs()
    SurfaceStyleMode.Texture -> mineTextureSpecs()
    SurfaceStyleMode.Glass -> mineGlassSpecs()
}

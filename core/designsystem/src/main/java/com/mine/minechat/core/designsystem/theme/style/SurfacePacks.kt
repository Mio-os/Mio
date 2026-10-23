package com.mine.minechat.core.designsystem.theme.style

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.GlassTintAlpha
import com.mine.minechat.core.designsystem.theme.extendColors
import com.mine.minechat.core.designsystem.theme.glassBorderColor
import com.mine.minechat.core.designsystem.theme.glassHazeStyle

// 块面（气泡/卡）玻璃模糊半径；输入框与提示条更轻（既有视觉档位）
private val BlockBlurRadius = 16.dp
private val ComposerBlurRadius = 12.dp
// 发丝描边宽
private val HairlineWidth = 1.dp
// 颗粒强度（drawRect alpha；对齐 haze 库默认噪点 0.15 的观感档，略强补偿无模糊的平色）
private const val GrainAlpha = 0.2f

/**
 * 风格选择器：风格身份 → 风格包的**唯一解析口**。
 * 未来 styleId 多风格（ColorOS / MIUI X / M3 …）在此换路由，组件侧消费语法不变。
 * @param useGlass 玻璃态是否成立（= 玻璃开关开 **且** 采样源在位；能力判断由组件完成后传入）
 */
@Composable
fun surfaceStylePack(useGlass: Boolean): SurfaceStylePack =
    if (useGlass) mineGlassPack() else mineSolidPack()

/** 玻璃槽位装配（顶层 @Composable：配方解析须组合期，局部函数不可标 @Composable）。 */
@Composable
private fun glassSlot(tint: Color, radius: Dp, stroke: SurfaceStroke): SurfaceStyle =
    SurfaceStyle(
        fill = SurfaceFill.Glass(tint, radius, glassHazeStyle(tint, radius)),
        stroke = stroke,
    )

/** 语义提示条槽（成功绿/报错红，方案 D7；值结构对拍 Sonner 0.4.0 ToastColors 三件套：底/字/边）：底 = ExtendColors 档1（浅=粉彩近纸、暗=语义染黑，明暗镜像自动成对）作噪点宿主；描边 = 档2 同系；投影 3dp；字色组件层取（AppSnackbarContent 直读色板，Tag 同例）。玻璃线退出 snackbar 槽（语义色是信息不是装饰），两包同配（未来风格族在此分叉）。 */
@Composable
private fun semanticSnackbarStyles(): Pair<SurfaceStyle, SurfaceStyle> {
    val extend = MaterialTheme.extendColors
    val noiseBrush = rememberGrainBrush(GrainTextures.softNoise)
    fun semantic(bg: Color, border: Color) = SurfaceStyle(
        fill = SurfaceFill.Grain(bg, noiseBrush, GrainAlpha),
        stroke = SurfaceStroke(Dimens.snackbarGlassBorderWidth, border),
        elevation = Dimens.snackbarElevation,
    )
    return semantic(extend.green1, extend.green2) to semantic(extend.red1, extend.red2)
}

/** 悬浮底栏槽（两包同配：`surfaceContainer` 实底 + 颗粒 + 发丝——用户拍板底栏永不走 haze 玻璃线，故不随 useGlass 翻面；实底不 lerp，保「深一档」分层身份）。 */
@Composable
private fun barGrainSlot(): SurfaceStyle = SurfaceStyle(
    fill = SurfaceFill.Grain(
        color = MaterialTheme.colorScheme.surfaceContainer,
        brush = rememberGrainBrush(GrainTextures.softNoise),
        grainAlpha = GrainAlpha,
    ),
    stroke = SurfaceStroke(HairlineWidth, glassBorderColor()),
)

/** 装箱盒弹窗外壳槽（**两包同配恒颗粒**）：独立窗口不做 haze 采样，底色沿用 MineSolid 的调和配方 + softNoise 颗粒 + 发丝。 */
@Composable
private fun dialogGrainSlot(): SurfaceStyle {
    val scheme = MaterialTheme.colorScheme
    return SurfaceStyle(
        fill = SurfaceFill.Grain(
            color = lerp(scheme.background, scheme.surfaceContainerHigh, GlassTintAlpha),
            brush = rememberGrainBrush(GrainTextures.softNoise),
            grainAlpha = GrainAlpha,
        ),
        stroke = SurfaceStroke(HairlineWidth, glassBorderColor()),
    )
}

/** 毛玻璃风格（现状收编）：tint@0.6 叠色 + 库内建噪点 + 发丝描边，全槽零投影。 */
@Composable
private fun mineGlassPack(): SurfaceStylePack {
    val scheme = MaterialTheme.colorScheme
    val hairline = SurfaceStroke(HairlineWidth, glassBorderColor())
    val (snackbarSuccess, snackbarError) = semanticSnackbarStyles()
    return SurfaceStylePack(
        assistantBubble = glassSlot(scheme.surfaceContainerHigh, BlockBlurRadius, hairline),
        userBubble = glassSlot(scheme.primaryContainer, BlockBlurRadius, hairline),
        composer = glassSlot(scheme.surfaceContainerLow, ComposerBlurRadius, hairline),
        thinking = glassSlot(scheme.surfaceContainerHigh, BlockBlurRadius, hairline),
        summary = glassSlot(scheme.surfaceContainerLow, BlockBlurRadius, hairline),
        codeBlock = glassSlot(scheme.surfaceContainer, BlockBlurRadius, hairline),
        details = glassSlot(scheme.surfaceContainer, BlockBlurRadius, hairline),
        imageBlock = glassSlot(scheme.surfaceContainer, BlockBlurRadius, hairline),
        snackbarSuccess = snackbarSuccess,
        snackbarError = snackbarError,
        bottomBar = barGrainSlot(),
        // 盒头卡在消息流内（有采样源）⇒ 跟玻璃闸；弹窗外壳恒颗粒（独立窗口不采样，见槽位 KDoc）
        foldedBox = glassSlot(scheme.surfaceContainerHigh, BlockBlurRadius, hairline),
        foldedBoxDialog = dialogGrainSlot(),
    )
}

/**
 * 纯色质感风格（复刻毛玻璃在纯色背景下的观感，无采样无模糊）：
 * 底色 = tint 与背景按 [GlassTintAlpha] 同权重调和（观感对齐玻璃 tint@0.6 的混色），
 * 叠 softlight 磨砂颗粒 + 发丝描边；snackbar 走语义双槽（同 MineGlass）。
 */
@Composable
private fun mineSolidPack(): SurfaceStylePack {
    val scheme = MaterialTheme.colorScheme
    val noiseBrush = rememberGrainBrush(GrainTextures.softNoise)
    val hairline = SurfaceStroke(HairlineWidth, glassBorderColor())
    val (snackbarSuccess, snackbarError) = semanticSnackbarStyles()
    fun grain(tint: Color, elevation: Dp = 0.dp) = SurfaceStyle(
        fill = SurfaceFill.Grain(
            color = lerp(scheme.background, tint, GlassTintAlpha),
            brush = noiseBrush,
            grainAlpha = GrainAlpha,
        ),
        stroke = hairline,
        elevation = elevation,
    )
    return SurfaceStylePack(
        assistantBubble = grain(scheme.surfaceContainerHigh),
        userBubble = grain(scheme.primaryContainer),
        composer = grain(scheme.surfaceContainerLow),
        thinking = grain(scheme.surfaceContainerHigh),
        summary = grain(scheme.surfaceContainerLow),
        codeBlock = grain(scheme.surfaceContainer),
        details = grain(scheme.surfaceContainer),
        imageBlock = grain(scheme.surfaceContainer),
        snackbarSuccess = snackbarSuccess,
        snackbarError = snackbarError,
        bottomBar = barGrainSlot(),
        foldedBox = grain(scheme.surfaceContainerHigh),
        foldedBoxDialog = dialogGrainSlot(),
    )
}

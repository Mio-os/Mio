package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.DefaultMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.ExtendColors
import com.mine.mio.core.model.StyleTuningValue

// 开放式 StylePack 内核契约（内核零具体风格硬编码，与桌面端 stylePack.ts 7+2 契约同构）。

enum class ChromeBlurTarget { None, BackgroundOnly, LiveContent }

enum class MioMotionMode { Standard, Expressive }

enum class SurfaceTranslucency { Full, Opaque }

enum class SurfaceElevation(val dp: Float) {
    None(0f), Inset(0f), Card(0f), Pill(0f), Raised(3f), FloatingBar(6f),
}

enum class CornerCurve { Circular, Squircle, Cut }

/** 统一圆角曲率工厂：按 [CornerCurve] 声明式生成四角对称或非对称的 [CornerBasedShape]。 */
fun cornerShapeFor(
    curve: CornerCurve,
    topStart: Dp,
    topEnd: Dp = topStart,
    bottomEnd: Dp = topStart,
    bottomStart: Dp = topStart,
): CornerBasedShape = when (curve) {
    CornerCurve.Circular -> RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)
    CornerCurve.Squircle -> ContinuousRoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)
    CornerCurve.Cut -> CutCornerShape(topStart, topEnd, bottomEnd, bottomStart)
}

@Immutable
data class MioStyleShapes(
    val xsCorner: Dp = Dimens.radiusXs,
    val smallCorner: Dp,
    val mediumCorner: Dp,
    val largeCorner: Dp,
    val groupOuterCorner: Dp,
    val groupInnerCorner: Dp,
    val groupItemSpacing: Dp,
    val bubbleTailCorner: Dp = 6.dp,
    val cornerCurve: CornerCurve = CornerCurve.Circular,
) {
    private val isSharpGeometry: Boolean
        get() = xsCorner <= 0.dp &&
            smallCorner <= 0.dp &&
            mediumCorner <= 0.dp &&
            largeCorner <= 0.dp &&
            groupOuterCorner <= 0.dp &&
            groupInnerCorner <= 0.dp

    fun shapeFor(radius: Dp): CornerBasedShape =
        cornerShapeFor(cornerCurve, if (isSharpGeometry) 0.dp else radius)

    fun shapeFor(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): CornerBasedShape =
        if (isSharpGeometry) {
            cornerShapeFor(cornerCurve, 0.dp)
        } else {
            cornerShapeFor(cornerCurve, topStart, topEnd, bottomEnd, bottomStart)
        }

    /** 映射到 Material 3 Shapes：保持 `RoundedCornerShape` 硬件 `SkRRect` 裁剪与阴影快路径。 */
    fun toMaterialShapes(): Shapes = Shapes(
        extraSmall = RoundedCornerShape(xsCorner),
        small = RoundedCornerShape(smallCorner),
        medium = RoundedCornerShape(mediumCorner),
        large = RoundedCornerShape(largeCorner),
        extraLarge = RoundedCornerShape(groupOuterCorner),
    )
}

@Immutable
data class MioStyleSpacing(
    val xxs: Dp = Dimens.spacingXxs,
    val xs: Dp = Dimens.spacingXs,
    val sm: Dp = Dimens.spacingSm,
    val s: Dp = Dimens.spacingS,
    val compact: Dp = Dimens.spacingCompact,
    val m: Dp = Dimens.spacingM,
    val l: Dp = Dimens.spacingL,
    val xl: Dp = Dimens.spacingLg,
    val xxl: Dp = Dimens.spacingXl,
    val pageSideInset: Dp = Dimens.pageSideInset,
    val pageBottomInset: Dp = Dimens.pageBottomInset,
)

@Immutable
data class MioStyleIcons(
    val xs: Dp = Dimens.iconXs,
    val sm: Dp = Dimens.iconSmall,
    val smMd: Dp = Dimens.iconSmMd,
    val md: Dp = Dimens.circleButtonIconMedium,
    val lg: Dp = Dimens.iconMedium,
)

@Immutable
data class MioStyleControls(
    val heightXs: Dp = Dimens.controlHeightXs,
    val heightSm: Dp = Dimens.valuePillHeight,
    val heightMd: Dp = Dimens.compactFieldMinHeight,
    val heightLg: Dp = Dimens.entityCardMoreSize,
    val createToolbarHeight: Dp = Dimens.createToolbarHeight,
    val dialogMaxWidthSm: Dp = Dimens.dialogMaxWidthSm,
    val dialogMaxWidthMd: Dp = Dimens.dialogMaxWidthMd,
    val dialogMaxWidthLg: Dp = Dimens.dialogMaxWidthLg,
    val popoverMaxHeight: Dp = Dimens.popoverMaxHeight,
)

@Immutable
data class MioStyleBorders(
    val hairline: Dp = Dimens.borderHairline,
    val strong: Dp = Dimens.borderStrong,
)

/**
 * Mio 开放式 `StylePack` 7+2 内核契约：
 * 1. 身份元信息（id / label / description）
 * 2. 声明式微调表（tuningSchema）
 * 3. 非破坏性偏好暂挂（suspensions）
 * 4. 完整设计 Token 刻度（tokens：shapes / geometry / spacing / icons / controls / borders / typography / motion）
 * 5. 色板派生函数（paletteTransform）
 * 6. 21 槽单基调表面编译器（surfaceCompiler）
 * 7. 导航模糊引脚（chromeBlurTarget）
 * + 扩展槽 1（iconPack / controlRenderer / chromeRenderer / chatStageRenderer）
 * + 扩展槽 2（previewCard 纯参数缩略图）
 */
@Immutable
data class StylePack(
    val id: String,
    val label: String,
    val description: String,
    val tuningSchema: StyleTuningSchema = StyleTuningSchema.Empty,
    val suspensions: PreferenceSuspensions = PreferenceSuspensions.None,
    val tokens: StylePackTokens = StylePackTokens(),
    val chromeBlurTarget: ChromeBlurTarget = ChromeBlurTarget.None,
    val iconPack: MioIconPack = DefaultMioIconPack,
    val controlRenderer: MioControlRenderer = MaterialControlRenderer,
    val chromeRenderer: MioPageChromeRenderer = FloatingPageChromeRenderer,
    val chatStageRenderer: MioChatStageRenderer = StandardChatStageRenderer,
    val paletteTransform: (
        baseScheme: ColorScheme,
        extendColors: ExtendColors,
        isDark: Boolean,
        tuning: Map<String, StyleTuningValue>,
    ) -> ResolvedPackPalette = { base, ext, _, _ -> ResolvedPackPalette(base, ext) },
    val surfaceCompiler: (
        palette: ResolvedPackPalette,
        isDark: Boolean,
        tuning: Map<String, StyleTuningValue>,
        allowGlass: Boolean,
    ) -> CompiledSurfacePack = { _, _, _, _ -> CompiledSurfacePack(emptySurfaceSpecPack(), emptySurfaceSpecPack()) },
    val previewCard: @Composable (palette: ColorScheme, isDark: Boolean) -> Unit = { _, _ -> },
    val isDebugOnly: Boolean = false,
) {
    val shapes: MioStyleShapes get() = tokens.geometry
    val spacing: MioStyleSpacing get() = tokens.spacing
    val icons: MioStyleIcons get() = tokens.icons
    val controls: MioStyleControls get() = tokens.controls
    val borders: MioStyleBorders get() = tokens.borders
    val motionMode: MioMotionMode
        get() = if (tokens.motion.paradigm == MotionParadigm.Expressive) {
            MioMotionMode.Expressive
        } else {
            MioMotionMode.Standard
        }

    @Composable
    fun PreviewCard(palette: ColorScheme, isDark: Boolean) = previewCard(palette, isDark)
}

typealias MioStyleKit = StylePack

/** 兼容入口：直接转发至唯一权威 [StylePackRegistry]。 */
object MioStyleKits {
    const val ID_FLOATING: String = StylePackRegistry.ID_FLOATING
    const val ID_NEUMORPHISM: String = StylePackRegistry.ID_NEUMORPHISM
    const val ID_LIQUID_GLASS: String = StylePackRegistry.ID_LIQUID_GLASS
    const val ID_M3E: String = StylePackRegistry.ID_M3E
    const val DEFAULT_ID: String = StylePackRegistry.DEFAULT_ID

    val Original: StylePack get() = StylePackRegistry.Original
    val Floating: StylePack get() = StylePackRegistry.Floating
    val Neumorphism: StylePack get() = StylePackRegistry.Neumorphism
    val LiquidGlass: StylePack get() = StylePackRegistry.LiquidGlass
    val M3e: StylePack get() = StylePackRegistry.M3e
    val Default: StylePack get() = StylePackRegistry.Default
    val builtIn: List<StylePack> get() = StylePackRegistry.builtIn

    fun register(kit: StylePack) = StylePackRegistry.register(kit)

    fun unregister(id: String): Boolean = StylePackRegistry.unregister(id)

    fun all(includeDebug: Boolean = false): List<StylePack> = StylePackRegistry.allVisible(includeDebug)

    fun resolve(id: String = DEFAULT_ID): StylePack = StylePackRegistry.resolve(id)
}

val LocalMioStyleKit = staticCompositionLocalOf { StylePackRegistry.Default }

@Composable
fun rememberMioStyleKit(styleKitId: String): StylePack {
    val registryRevision by StylePackRegistry.revision.collectAsState()
    return remember(styleKitId, registryRevision) { StylePackRegistry.resolve(id = styleKitId) }
}

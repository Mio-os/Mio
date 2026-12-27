package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.icon.DefaultMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.packs.liquidglass.LiquidGlassPack
import com.mine.mio.core.designsystem.theme.style.packs.m3e.M3ePack
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismPack
import com.mine.mio.core.designsystem.theme.style.packs.original.MioOriginalPack
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

// 全局界面骨相（StyleKit · 三层正交架构第 1 层：骨相 × 面料 × 色彩，与桌面端 styleKits.ts 契约同构）。
enum class MioPageChrome { Classic, Floating, Expressive }

enum class ChromeBlurTarget { None, BackgroundOnly, LiveContent }

enum class MioMotionMode { Standard, Expressive }

enum class MioTypographyMode { Standard, Expressive }

/** 交互控件物理皮肤协议（严禁按具体风格 ID 分支）。 */
enum class ControlSkin { Material, TactileMonolith, LiquidCrystal }

/** 画布主题色域覆盖协议（供 `MioTheme` 零特判应用）。 */
enum class CanvasThemeMode { Standard, MonolithBase, LiquidGlassOled }

@Immutable
data class MioControlTheme(
    val skin: ControlSkin = ControlSkin.Material,
    val accentIndicatorDot: Boolean = false,
    val pressFlipsToInset: Boolean = false,
    val flattenGroupedCards: Boolean = false,
    val fieldUsesInsetWell: Boolean = false,
)

enum class SurfaceTranslucency { Full, Opaque }

enum class SurfaceElevation(val dp: Float) {
    None(0f), Inset(0f), Card(0f), Pill(0f), Raised(3f), FloatingBar(6f),
}

enum class GroupCardVariant { Split, SingleEtched, SingleHairlineInset }

enum class CornerCurve { Circular, Squircle }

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
}

@Immutable
data class SurfaceSlotTopology(
    val elevation: SurfaceElevation,
    val translucency: SurfaceTranslucency,
)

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
    val groupCardVariant: GroupCardVariant = GroupCardVariant.Split,
    val cornerCurve: CornerCurve = CornerCurve.Circular,
) {
    fun shapeFor(radius: Dp): CornerBasedShape = cornerShapeFor(cornerCurve, radius)

    fun shapeFor(topStart: Dp, topEnd: Dp, bottomEnd: Dp, bottomStart: Dp): CornerBasedShape =
        cornerShapeFor(cornerCurve, topStart, topEnd, bottomEnd, bottomStart)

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

@Immutable
data class MioStyleSurfaceCapabilities(
    val defaultPresetId: String,
    val supportedKinds: List<SurfaceBaseKind>,
)

@Immutable
data class MioStyleKit(
    val id: String,
    val label: String,
    val description: String,
    val pageChrome: MioPageChrome,
    val shapes: MioStyleShapes,
    val spacing: MioStyleSpacing = MioStyleSpacing(),
    val icons: MioStyleIcons = MioStyleIcons(),
    val controls: MioStyleControls = MioStyleControls(),
    val borders: MioStyleBorders = MioStyleBorders(),
    val canvasThemeMode: CanvasThemeMode = CanvasThemeMode.Standard,
    val controlTheme: MioControlTheme = MioControlTheme(),
    val surfaceCapabilities: MioStyleSurfaceCapabilities,
    val slotTopology: Map<SurfaceSlot, SurfaceSlotTopology>,
    val chromeBlurTarget: ChromeBlurTarget = ChromeBlurTarget.None,
    val motionMode: MioMotionMode = MioMotionMode.Standard,
    val typographyMode: MioTypographyMode = MioTypographyMode.Standard,
    val controlRenderer: MioControlRenderer = MaterialControlRenderer,
    val chromeRenderer: MioPageChromeRenderer = FloatingPageChromeRenderer,
    val iconPack: MioIconPack = DefaultMioIconPack,
) {
    fun topologyFor(slot: SurfaceSlot): SurfaceSlotTopology =
        requireNotNull(slotTopology[slot]) { "骨相槽位拓扑未登记: $slot" }
}

object MioStyleKits {
    const val ID_FLOATING: String = EffectSettings.FLOATING_STYLE_KIT_ID
    const val ID_NEUMORPHISM: String = EffectSettings.NEUMORPHISM_STYLE_KIT_ID
    const val ID_LIQUID_GLASS: String = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID
    const val ID_M3E: String = EffectSettings.M3E_STYLE_KIT_ID
    const val DEFAULT_ID: String = ID_FLOATING

    val Original: MioStyleKit = MioOriginalPack
    val Floating: MioStyleKit get() = Original
    val Neumorphism: MioStyleKit = NeumorphismPack
    val LiquidGlass: MioStyleKit = LiquidGlassPack
    val M3e: MioStyleKit = M3ePack
    val Default: MioStyleKit = Original

    val builtIn: List<MioStyleKit> = listOf(Original, Neumorphism, LiquidGlass, M3e)
    private val customRegistry = LinkedHashMap<String, MioStyleKit>()

    /** 动态注册外部导入或运行期扩展的 `MioStyleKit`，自动同步其声明的默认材质包映射。 */
    fun register(kit: MioStyleKit) {
        SurfacePackRecipes.registerStyleKitDefaultPreset(kit.id, kit.surfaceCapabilities.defaultPresetId)
        synchronized(customRegistry) {
            customRegistry[kit.id] = kit
        }
    }

    fun all(customKits: List<MioStyleKit> = emptyList()): List<MioStyleKit> {
        val merged = LinkedHashMap<String, MioStyleKit>(builtIn.size + customKits.size + 4)
        for (kit in builtIn) merged[kit.id] = kit
        synchronized(customRegistry) {
            for ((id, kit) in customRegistry) merged[id] = kit
        }
        for (kit in customKits) merged[kit.id] = kit
        return merged.values.toList()
    }

    fun resolve(
        id: String = DEFAULT_ID,
        customKits: List<MioStyleKit> = emptyList(),
    ): MioStyleKit {
        val normalizedId = EffectSettings.normalizeStyleKitId(id)
        builtIn.firstOrNull { it.id == normalizedId }?.let { return it }
        customKits.firstOrNull { it.id == normalizedId }?.let {
            SurfacePackRecipes.registerStyleKitDefaultPreset(it.id, it.surfaceCapabilities.defaultPresetId)
            return it
        }
        synchronized(customRegistry) {
            customRegistry[normalizedId]?.let { return it }
        }
        return Default
    }
}

val LocalMioStyleKit = staticCompositionLocalOf { MioStyleKits.Default }

@Composable
fun rememberMioStyleKit(
    styleKitId: String,
    customKits: List<MioStyleKit> = emptyList(),
): MioStyleKit =
    remember(styleKitId, customKits) { MioStyleKits.resolve(id = styleKitId, customKits = customKits) }

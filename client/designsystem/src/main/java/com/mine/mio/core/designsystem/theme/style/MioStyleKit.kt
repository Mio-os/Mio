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
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

// 全局界面骨相（StyleKit · 三层正交架构第 1 层：骨相 × 面料 × 色彩，与桌面端 styleKits.ts 契约同构）：
// 骨相 = 可热插拔「CPU 风格包」，完整接管页面骨架形态、画布色域协议、控件协议、圆角/分组几何与 21 槽空间拓扑。

enum class MioPageChrome {
    /** 经典折叠顶栏骨架 */
    Classic,

    /** 透明悬浮大标题 + 全出血穿行骨架 */
    Floating,

    /** Material 3 Expressive 顶部栏与浮动工具栏骨架 */
    Expressive,
}

enum class ChromeBlurTarget {
    None,
    BackgroundOnly,
    LiveContent,
}

enum class MioMotionMode {
    Standard,
    Expressive,
}

enum class MioTypographyMode {
    Standard,
    Expressive,
}

/** 交互控件物理皮肤协议（主板按此协议渲染开关/分段/按钮/芯片/输入框/滑块，严禁按具体风格 ID 分支）。 */
enum class ControlSkin {
    /** 标准 Material 3 交互控件 */
    Material,

    /** 哑光同色一体压模硬件控件（外凸按压翻内凹 + 5dp LED 指示点 + 内凹输入槽） */
    TactileMonolith,

    /** Apple HIG 无色光学水晶与清爽实底控件（超椭圆曲率 + 0.5dp 发丝线） */
    LiquidCrystal,
}

/** 画布主题色域覆盖协议（供 `MioTheme` 零特判应用，绝不在 `Theme.kt` 写 `when (styleKit.id)`）。 */
enum class CanvasThemeMode {
    Standard,
    MonolithBase,
    LiquidGlassOled,
}

@Immutable
data class MioControlTheme(
    val skin: ControlSkin = ControlSkin.Material,
    /** 是否在主按钮/激活胶囊/开关圆珠/选中芯片点亮 5dp 主题色实体指示灯（方案 A） */
    val accentIndicatorDot: Boolean = false,
    /** 按下可点外凸控件时是否瞬间翻转为内凹态 */
    val pressFlipsToInset: Boolean = false,
    /** 成组列表卡是否保持全圆角与呼吸间距以防相邻外阴影碰撞 */
    val flattenGroupedCards: Boolean = false,
    /** 输入框是否采用内凹物理槽（标签外置顶部防切割内阴影） */
    val fieldUsesInsetWell: Boolean = false,
)

enum class SurfaceTranslucency {
    /** 允许消费玻璃面料的实时模糊透光（仍受嵌套玻璃保护降级约束） */
    Full,

    /** 该槽位强制走非模糊实底/质感面（如提示胶囊、底栏与弹窗外壳） */
    Opaque,
}

enum class SurfaceElevation(val dp: Float) {
    None(0f),
    Inset(0f),
    Card(0f),
    Pill(0f),
    Raised(3f),
    FloatingBar(6f),
}

enum class GroupCardVariant {
    /** 经典 2dp 拼缝分段卡片 */
    Split,

    /** 纯新拟态整壳外凸卡 + 2dp 双线物理蚀刻凹缝 */
    SingleEtched,

    /** iOS Inset Grouped 清爽整壳卡 + 16dp 缩进 0.5dp 发丝线 */
    SingleHairlineInset,
}

enum class CornerCurve {
    Circular,
    Squircle,
}

/** 统一圆角曲率工厂：按 [CornerCurve] 声明式生成四角对称或非对称的 [CornerBasedShape]（全仓单一真相源）。 */
fun cornerShapeFor(
    curve: CornerCurve,
    topStart: Dp,
    topEnd: Dp = topStart,
    bottomEnd: Dp = topStart,
    bottomStart: Dp = topStart,
): CornerBasedShape = when (curve) {
    CornerCurve.Circular -> RoundedCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )
    CornerCurve.Squircle -> ContinuousRoundedCornerShape(
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )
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

    fun shapeFor(
        topStart: Dp,
        topEnd: Dp,
        bottomEnd: Dp,
        bottomStart: Dp,
    ): CornerBasedShape = cornerShapeFor(
        curve = cornerCurve,
        topStart = topStart,
        topEnd = topEnd,
        bottomEnd = bottomEnd,
        bottomStart = bottomStart,
    )

    /** 映射到 Material 3 Shapes：保持 `RoundedCornerShape` 硬件 `SkRRect` 裁剪与阴影快路径。 */
    fun toMaterialShapes(): Shapes = Shapes(
        extraSmall = RoundedCornerShape(xsCorner),
        small = RoundedCornerShape(smallCorner),
        medium = RoundedCornerShape(mediumCorner),
        large = RoundedCornerShape(largeCorner),
        extraLarge = RoundedCornerShape(groupOuterCorner),
    )
}

/** G3. 可随 UI 风格整套替换的间距与留白槽位（与桌面端 `kits/<id>.css` `--mio-space-*` 同构） */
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

/** G4. 可随 UI 风格替换的标准图标尺寸槽位 */
@Immutable
data class MioStyleIcons(
    val xs: Dp = Dimens.iconXs,
    val sm: Dp = Dimens.iconSmall,
    val smMd: Dp = Dimens.iconSmMd,
    val md: Dp = Dimens.circleButtonIconMedium,
    val lg: Dp = Dimens.iconMedium,
)

/** G5~G6. 可随 UI 风格替换的控件视觉高度与弹层理想宽/高上限槽位 */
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

/** G7. 可随 UI 风格替换的描边粗细槽位 */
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

private val DefaultSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Full),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
)

private val FloatingSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> =
    DefaultSlotTopology + (
        SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Full)
    )

private val NeumorphismSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Opaque),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
)

private val LiquidGlassSlotTopology: Map<SurfaceSlot, SurfaceSlotTopology> = mapOf(
    SurfaceSlot.AssistantBubble to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.UserBubble to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Composer to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Full),
    SurfaceSlot.Thinking to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Summary to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CodeBlock to SurfaceSlotTopology(SurfaceElevation.Inset, SurfaceTranslucency.Opaque),
    SurfaceSlot.Details to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ImageBlock to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarSuccess to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.SnackbarError to SurfaceSlotTopology(SurfaceElevation.Raised, SurfaceTranslucency.Opaque),
    SurfaceSlot.BottomBar to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Full),
    SurfaceSlot.FoldedBox to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.FoldedBoxDialog to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.Pill to SurfaceSlotTopology(SurfaceElevation.Pill, SurfaceTranslucency.Full),
    SurfaceSlot.Card to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.CardSelected to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlRaised to SurfaceSlotTopology(SurfaceElevation.Card, SurfaceTranslucency.Opaque),
    SurfaceSlot.ControlInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogSurface to SurfaceSlotTopology(SurfaceElevation.FloatingBar, SurfaceTranslucency.Opaque),
    SurfaceSlot.DialogInset to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
    SurfaceSlot.Badge to SurfaceSlotTopology(SurfaceElevation.None, SurfaceTranslucency.Opaque),
)

private val NeumorphismShapes = MioStyleShapes(
    xsCorner = 10.dp,
    smallCorner = 12.dp,
    mediumCorner = 15.dp,
    largeCorner = 18.dp,
    groupOuterCorner = 18.dp,
    groupInnerCorner = 14.dp,
    groupItemSpacing = 12.dp,
    bubbleTailCorner = 11.dp,
    groupCardVariant = GroupCardVariant.SingleEtched,
    cornerCurve = CornerCurve.Circular,
)

private val LiquidGlassShapes = MioStyleShapes(
    xsCorner = 6.dp,
    smallCorner = 10.dp,
    mediumCorner = 13.dp,
    largeCorner = 16.dp,
    groupOuterCorner = 13.dp,
    groupInnerCorner = 4.dp,
    groupItemSpacing = 2.dp,
    bubbleTailCorner = 6.dp,
    groupCardVariant = GroupCardVariant.SingleHairlineInset,
    cornerCurve = CornerCurve.Squircle,
)

private val DefaultShapes = MioStyleShapes(
    smallCorner = 8.dp,
    mediumCorner = Dimens.editorFieldCorner,
    largeCorner = 16.dp,
    groupOuterCorner = Dimens.cardGroupCorner,
    groupInnerCorner = Dimens.cardGroupInnerCorner,
    groupItemSpacing = Dimens.cardGroupItemSpacing,
)

object MioStyleKits {
    const val ID_CLASSIC: String = EffectSettings.DEFAULT_STYLE_KIT_ID
    const val ID_FLOATING: String = EffectSettings.FLOATING_STYLE_KIT_ID
    const val ID_NEUMORPHISM: String = EffectSettings.NEUMORPHISM_STYLE_KIT_ID
    const val ID_LIQUID_GLASS: String = EffectSettings.LIQUID_GLASS_STYLE_KIT_ID
    const val DEFAULT_ID: String = ID_CLASSIC

    private val AllSurfaceKinds = listOf(
        SurfaceBaseKind.Solid,
        SurfaceBaseKind.Grain,
        SurfaceBaseKind.Glass,
    )

    private val LiquidGlassSurfaceKinds = listOf(
        SurfaceBaseKind.LiquidGlass,
        SurfaceBaseKind.Glass,
        SurfaceBaseKind.Solid,
    )

    val Classic: MioStyleKit = MioStyleKit(
        id = ID_CLASSIC,
        label = "经典简洁",
        description = "经典折叠顶栏、拼合圆角分组与分层投影",
        pageChrome = MioPageChrome.Classic,
        shapes = DefaultShapes,
        surfaceCapabilities = MioStyleSurfaceCapabilities(
            defaultPresetId = SurfacePackRecipes.ID_GRAIN,
            supportedKinds = AllSurfaceKinds,
        ),
        slotTopology = DefaultSlotTopology,
        chromeRenderer = ClassicPageChromeRenderer,
    )

    val Floating: MioStyleKit = MioStyleKit(
        id = ID_FLOATING,
        label = "沉浸悬浮",
        description = "透明悬浮大标题、全出血穿行顶栏与分层投影",
        pageChrome = MioPageChrome.Floating,
        shapes = DefaultShapes,
        surfaceCapabilities = MioStyleSurfaceCapabilities(
            defaultPresetId = SurfacePackRecipes.ID_GLASS,
            supportedKinds = AllSurfaceKinds,
        ),
        slotTopology = DefaultSlotTopology,
        chromeBlurTarget = ChromeBlurTarget.BackgroundOnly,
        chromeRenderer = FloatingPageChromeRenderer,
    )

    val Neumorphism: MioStyleKit = MioStyleKit(
        id = ID_NEUMORPHISM,
        label = "纯新拟态",
        description = "同色一体哑光母板、双影微浮雕、2dp 蚀刻缝与柔和尾角",
        pageChrome = MioPageChrome.Classic,
        shapes = NeumorphismShapes,
        spacing = MioStyleSpacing(pageSideInset = 16.dp),
        canvasThemeMode = CanvasThemeMode.MonolithBase,
        controlTheme = MioControlTheme(
            skin = ControlSkin.TactileMonolith,
            accentIndicatorDot = true,
            pressFlipsToInset = true,
            flattenGroupedCards = true,
            fieldUsesInsetWell = true,
        ),
        surfaceCapabilities = MioStyleSurfaceCapabilities(
            defaultPresetId = SurfacePackRecipes.ID_NEUMORPHISM,
            supportedKinds = listOf(SurfaceBaseKind.Monolith),
        ),
        slotTopology = NeumorphismSlotTopology,
        chromeRenderer = ClassicPageChromeRenderer,
    )

    val LiquidGlass: MioStyleKit = MioStyleKit(
        id = ID_LIQUID_GLASS,
        label = "iOS 液态玻璃",
        description = "无色水晶折射悬浮栏、超椭圆连续圆角与 0.5dp 发丝分组",
        pageChrome = MioPageChrome.Floating,
        shapes = LiquidGlassShapes,
        canvasThemeMode = CanvasThemeMode.LiquidGlassOled,
        controlTheme = MioControlTheme(
            skin = ControlSkin.LiquidCrystal,
            accentIndicatorDot = false,
            pressFlipsToInset = false,
            flattenGroupedCards = false,
            fieldUsesInsetWell = false,
        ),
        surfaceCapabilities = MioStyleSurfaceCapabilities(
            defaultPresetId = SurfacePackRecipes.ID_LIQUID_GLASS,
            supportedKinds = LiquidGlassSurfaceKinds,
        ),
        slotTopology = LiquidGlassSlotTopology,
        chromeBlurTarget = ChromeBlurTarget.LiveContent,
        chromeRenderer = FloatingPageChromeRenderer,
    )

    val Default: MioStyleKit = Classic

    val builtIn: List<MioStyleKit> = listOf(Classic, Floating, Neumorphism, LiquidGlass)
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
        builtIn.firstOrNull { it.id == id }?.let { return it }
        customKits.firstOrNull { it.id == id }?.let {
            SurfacePackRecipes.registerStyleKitDefaultPreset(it.id, it.surfaceCapabilities.defaultPresetId)
            return it
        }
        synchronized(customRegistry) {
            customRegistry[id]?.let { return it }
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

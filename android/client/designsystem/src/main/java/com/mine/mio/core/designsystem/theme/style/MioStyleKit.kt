package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.model.StyleTuningValue

// 开放式 StylePack 内核契约（内核零具体风格硬编码、数据/色彩全必填零静默兜底）。

enum class ChromeBlurTarget { None, BackgroundOnly, LiveContent }

/** OS 风格包显式能力集合（替代已退役的 `PreferenceSuspensions`）：零暂挂补丁，未声明即不渲染。 */
enum class StyleCapability { Wallpaper, InkPack }

/** 单源能力查询纯函数：判断指定 [pack] 是否声明支持 [capability]。 */
fun packSupportsCapability(pack: StylePack, capability: StyleCapability): Boolean =
    capability in pack.capabilities

enum class MioMotionMode { Standard, Expressive }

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
data class MioStyleSpacing(
    val xxs: Dp,
    val xs: Dp,
    val sm: Dp,
    val s: Dp,
    val compact: Dp,
    val m: Dp,
    val l: Dp,
    val xl: Dp,
    val xxl: Dp,
    val pageSideInset: Dp,
    val pageBottomInset: Dp,
)

@Immutable
data class MioStyleIcons(
    val xs: Dp,
    val sm: Dp,
    val smMd: Dp,
    val md: Dp,
    val lg: Dp,
)

@Immutable
data class MioStyleControls(
    val heightXs: Dp,
    val heightSm: Dp,
    val heightMd: Dp,
    val heightLg: Dp,
    val createToolbarHeight: Dp,
    val dialogMaxWidthSm: Dp,
    val dialogMaxWidthMd: Dp,
    val dialogMaxWidthLg: Dp,
    val popoverMaxHeight: Dp,
)

@Immutable
data class MioStyleBorders(
    val hairline: Dp,
    val strong: Dp,
)

/**
 * Mio 开放式 `StylePack` 内核契约：
 * - 数据/色彩/表面/能力/策略/缩略预览契约与全部 5 大交互渲染器槽位
 *   （`iconPack`/`controlRenderer`/`compositeRenderer`/`chromeRenderer`/`chatStageRenderer`）
 *   全部编译期非空必填且零默认参数，彻底杜绝 L2A 静默兜底回退。
 */
@Immutable
data class StylePack(
    val id: String,
    val label: String,
    val description: String,
    val colorPolicy: ColorPolicy,
    val capabilities: Set<StyleCapability>,
    val tuningSchema: StyleTuningSchema,
    val tokens: StylePackTokens,
    val chromeBlurTarget: ChromeBlurTarget,
    val resolveColors: (
        baseInput: BaseColorInput,
        tuning: Map<String, StyleTuningValue>,
    ) -> ResolvedStyleColors,
    val surfaceCompiler: (
        colors: ResolvedStyleColors,
        isDark: Boolean,
        tuning: Map<String, StyleTuningValue>,
        allowGlass: Boolean,
    ) -> CompiledSurfacePack,
    val previewCard: @Composable (baseInput: BaseColorInput) -> Unit,
    val iconPack: MioIconPack,
    val controlRenderer: MioControlRenderer,
    val compositeRenderer: MioCompositeRenderer,
    val chromeRenderer: MioPageChromeRenderer,
    val chatStageRenderer: MioChatStageRenderer,
    val isDebugOnly: Boolean = false,
) {
    val shapes: StyleShapeTokens get() = tokens.shapes
    val spacing: MioStyleSpacing get() = tokens.spacing
    val icons: MioStyleIcons get() = tokens.icons
    val controls: MioStyleControls get() = tokens.controls
    val borders: MioStyleBorders get() = tokens.borders
    val baselines: StyleBaselines get() = tokens.baselines
    val motionMode: MioMotionMode
        get() = if (tokens.motion.paradigm == MotionParadigm.Expressive) {
            MioMotionMode.Expressive
        } else {
            MioMotionMode.Standard
        }

    @Composable
    fun PreviewCard(baseInput: BaseColorInput) = previewCard(baseInput)
}

typealias MioStyleKit = StylePack

/** 开放式动态转发入口（零具体风格包静态别名与硬编码 ID）。 */
object MioStyleKits {
    val primaryPackId: String get() = StylePackRegistry.primaryPackId

    fun register(kit: StylePack) = StylePackRegistry.register(kit)

    fun unregister(id: String): Boolean = StylePackRegistry.unregister(id)

    fun all(includeDebug: Boolean = false): List<StylePack> = StylePackRegistry.allVisible(includeDebug)

    fun resolve(id: String = StylePackRegistry.primaryPackId): StylePack = StylePackRegistry.resolve(id)
}

val LocalMioStyleKit = staticCompositionLocalOf<StylePack> {
    error("No StylePack provided. Wrap UI in ProvideMioStyleHost.")
}

@Composable
fun rememberMioStyleKit(styleKitId: String): StylePack {
    val registryRevision by StylePackRegistry.revision.collectAsState()
    return remember(styleKitId, registryRevision) { StylePackRegistry.resolve(id = styleKitId) }
}

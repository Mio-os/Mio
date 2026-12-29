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
import com.mine.mio.core.designsystem.icon.DefaultMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconPack
import com.mine.mio.core.designsystem.theme.BaseColorInput
import com.mine.mio.core.designsystem.theme.ColorPolicy
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.ResolvedStyleColors
import com.mine.mio.core.model.StyleTuningValue

// 开放式 StylePack 内核契约（内核零具体风格硬编码、数据/色彩全必填零静默兜底）。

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
 * Mio 开放式 `StylePack` 内核契约：
 * - 数据/色彩/表面/策略/缩略预览契约（`id`、`label`、`description`、`colorPolicy`、`tuningSchema`、
 *   `suspensions`、`tokens`、`chromeBlurTarget`、`resolveColors`、`surfaceCompiler`、`previewCard`）
 *   全部编译期非空必填且无默认值；
 * - 仅 4 类交互渲染器扩展槽（`iconPack`/`controlRenderer`/`chromeRenderer`/`chatStageRenderer`）
 *   保留 L2A 中性标准实现，支撑未来纯数据外部格式包。
 */
@Immutable
data class StylePack(
    val id: String,
    val label: String,
    val description: String,
    val colorPolicy: ColorPolicy,
    val tuningSchema: StyleTuningSchema,
    val suspensions: PreferenceSuspensions,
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
    val iconPack: MioIconPack = DefaultMioIconPack,
    val controlRenderer: MioControlRenderer = MaterialControlRenderer,
    val chromeRenderer: MioPageChromeRenderer = FloatingPageChromeRenderer,
    val chatStageRenderer: MioChatStageRenderer = StandardChatStageRenderer,
    val isDebugOnly: Boolean = false,
) {
    val shapes: StyleShapeTokens get() = tokens.shapes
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

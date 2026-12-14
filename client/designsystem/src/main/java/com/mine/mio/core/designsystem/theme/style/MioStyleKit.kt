package com.mine.mio.core.designsystem.theme.style

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.model.EffectSettings
import com.mine.mio.core.model.SurfaceBaseKind
import com.mine.mio.core.model.SurfacePackRecipes

// 全局界面骨相（StyleKit · 三层正交架构第 1 层：骨相 × 面料 × 色彩，与桌面端 styleKits.ts 契约同构）：
// 骨相完整接管页面骨架形态（经典折叠顶栏 vs 透明悬浮大标题）、圆角/分组几何与 13 槽空间拓扑（投影 + 透光权限）。

enum class MioPageChrome {
    /** 经典折叠顶栏骨架 */
    Classic,

    /** 透明悬浮大标题 + 全出血穿行骨架 */
    Floating,
}

enum class SurfaceTranslucency {
    /** 允许消费玻璃面料的实时模糊透光（仍受嵌套玻璃保护降级约束） */
    Full,

    /** 该槽位强制走非模糊实底/质感面（如提示胶囊、底栏与弹窗外壳） */
    Opaque,
}

enum class SurfaceElevation(val dp: Float) {
    None(0f),
    Raised(3f),
    FloatingBar(6f),
}

@Immutable
data class SurfaceSlotTopology(
    val elevation: SurfaceElevation,
    val translucency: SurfaceTranslucency,
)

@Immutable
data class MioStyleShapes(
    val smallCorner: Dp,
    val mediumCorner: Dp,
    val largeCorner: Dp,
    val groupOuterCorner: Dp,
    val groupInnerCorner: Dp,
    val groupItemSpacing: Dp,
) {
    fun toMaterialShapes(): Shapes = Shapes(
        small = RoundedCornerShape(smallCorner),
        medium = RoundedCornerShape(mediumCorner),
        large = RoundedCornerShape(largeCorner),
    )
}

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
    val surfaceCapabilities: MioStyleSurfaceCapabilities,
    val slotTopology: Map<SurfaceSlot, SurfaceSlotTopology>,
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
    const val DEFAULT_ID: String = ID_CLASSIC

    private val AllSurfaceKinds = listOf(
        SurfaceBaseKind.Solid,
        SurfaceBaseKind.Grain,
        SurfaceBaseKind.Glass,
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
    )

    val Default: MioStyleKit = Classic

    val builtIn: List<MioStyleKit> = listOf(Classic, Floating)

    fun resolve(id: String = DEFAULT_ID): MioStyleKit =
        builtIn.firstOrNull { it.id == id } ?: Default
}

val LocalMioStyleKit = staticCompositionLocalOf { MioStyleKits.Default }

@Composable
fun rememberMioStyleKit(styleKitId: String): MioStyleKit =
    remember(styleKitId) { MioStyleKits.resolve(id = styleKitId) }

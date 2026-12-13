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
import com.mine.mio.core.model.PageLayoutMode

// 全局界面骨相（StyleKit · 三层正交架构第 1 层：骨相 × 面料 × 色彩，与桌面端 styleKits.ts 契约同构）：
// 骨相只声明圆角/分组几何、页面骨架形态与 13 槽空间拓扑（投影高度 + 透光权限），不混入具体色值或模糊颗粒配方。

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
data class MioStyleKit(
    val id: String,
    val label: String,
    val description: String,
    val pageLayout: PageLayoutMode,
    val shapes: MioStyleShapes,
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

object MioStyleKits {
    const val DEFAULT_ID: String = EffectSettings.DEFAULT_STYLE_KIT_ID

    val Default: MioStyleKit = MioStyleKit(
        id = DEFAULT_ID,
        label = "Mio 默认风格",
        description = "拼合圆角分组、可折叠顶栏与分层投影",
        pageLayout = PageLayoutMode.Simple,
        shapes = MioStyleShapes(
            smallCorner = 8.dp,
            mediumCorner = Dimens.editorFieldCorner,
            largeCorner = 16.dp,
            groupOuterCorner = Dimens.cardGroupCorner,
            groupInnerCorner = Dimens.cardGroupInnerCorner,
            groupItemSpacing = Dimens.cardGroupItemSpacing,
        ),
        slotTopology = DefaultSlotTopology,
    )

    val builtIn: List<MioStyleKit> = listOf(Default)

    fun resolve(
        id: String = DEFAULT_ID,
        pageLayout: PageLayoutMode = PageLayoutMode.Simple,
    ): MioStyleKit {
        val base = builtIn.firstOrNull { it.id == id } ?: Default
        return if (base.pageLayout == pageLayout) base else base.copy(pageLayout = pageLayout)
    }
}

val LocalMioStyleKit = staticCompositionLocalOf { MioStyleKits.Default }

@Composable
fun rememberMioStyleKit(
    styleKitId: String,
    pageLayoutMode: PageLayoutMode,
): MioStyleKit = remember(styleKitId, pageLayoutMode) {
    MioStyleKits.resolve(id = styleKitId, pageLayout = pageLayoutMode)
}

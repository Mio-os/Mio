package com.mine.mio.core.designsystem.theme.style.packs.m3e

import com.mine.mio.core.designsystem.theme.styleColors
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.MioHomeNavCenterAction
import com.mine.mio.core.designsystem.theme.style.MioHomeNavTabItem
import com.mine.mio.core.designsystem.theme.style.MotionParadigm
import com.mine.mio.core.designsystem.theme.style.SurfaceFill
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import kotlin.math.abs
import kotlin.math.roundToInt

private val HomeBarZeroDp = 0.dp
private val HomeBarMarginH = 16.dp
private val HomeBarBottomMargin = 14.dp
private val HomeBarHeight = 64.dp
private val HomeBarInnerPadding = 8.dp
private val HomeBarIndicatorHeight = 44.dp
private val HomeBarIndicatorInsetH = 4.dp
private val HomeBarTabTouchHeight = 48.dp
private val HomeBarTabIconSize = 23.dp
private val HomeBarOrbSize = 48.dp
private val HomeBarOrbIconSize = 22.dp
private const val HomeBarTotalSlots = 5
private const val HomeBarCenterSlot = 2
private const val HomeBarPressScaleOrb = 0.90f
private const val HomeBarPressScaleTab = 0.92f
private const val OrbRestCornerFraction = 1f / 3f

internal const val M3E_HOME_INDICATOR_TAG = "mio_m3e_home_indicator"
internal const val M3E_HOME_TOOLBAR_TAG = "mio_m3e_home_floating_toolbar"

private val OrbRestPolygon: RoundedPolygon by lazy {
    RoundedPolygon.rectangle(
        width = 1f,
        height = 1f,
        rounding = CornerRounding(radius = OrbRestCornerFraction),
    ).normalized()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun M3eHomeBottomBar(
    tabs: List<MioHomeNavTabItem>,
    selectedTabIndex: Int,
    centerAction: MioHomeNavCenterAction,
    pagerPosition: (() -> Float)?,
    modifier: Modifier = Modifier,
) {
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val slotProvider: () -> Float = if (pagerPosition != null) {
        remember(pagerPosition) { { pagePositionToM3eSlot(pagerPosition()) } }
    } else {
        val animatedSlot = animateFloatAsState(
            targetValue = tabIndexToSlot(selectedTabIndex).toFloat(),
            animationSpec = if (instant) snap() else MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "m3eHomeBarSlot",
        )
        remember(animatedSlot) { { animatedSlot.value } }
    }
    val scheme = MaterialTheme.styleColors.colorScheme
    val barColor = (LocalSurfaceEngine.current.surface(SurfaceSlot.BottomBar, null).fill as? SurfaceFill.Solid)?.color
        ?: scheme.surfaceContainerHigh
    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = HomeBarMarginH, end = HomeBarMarginH, bottom = HomeBarBottomMargin),
    ) {
        HorizontalFloatingToolbar(
            expanded = true,
            modifier = Modifier
                .fillMaxWidth()
                .height(HomeBarHeight)
                .testTag(M3E_HOME_TOOLBAR_TAG),
            colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                toolbarContainerColor = barColor,
                toolbarContentColor = scheme.onSurface,
            ),
            contentPadding = PaddingValues(horizontal = HomeBarInnerPadding, vertical = HomeBarZeroDp),
            shape = CircleShape,
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.CenterStart,
            ) {
                val slotWidth = maxWidth / HomeBarTotalSlots
                val indicatorWidth = (slotWidth - HomeBarIndicatorInsetH * 2).coerceAtLeast(HomeBarIndicatorHeight)
                val indicatorInset = (slotWidth - indicatorWidth) / 2f
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset((slotWidth.toPx() * slotProvider() + indicatorInset.toPx()).roundToInt(), 0)
                        }
                        .semantics(mergeDescendants = true) {}
                        .testTag(M3E_HOME_INDICATOR_TAG)
                        .width(indicatorWidth)
                        .height(HomeBarIndicatorHeight)
                        .background(scheme.secondaryContainer, CircleShape),
                )
                val currentSlot = slotProvider()
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    tabs.take(2).forEachIndexed { idx, tab ->
                        M3eHomeTabButton(tab, m3eSlotEmphasis(currentSlot, idx))
                    }
                    M3eHomeCenterOrb(centerAction)
                    tabs.drop(2).take(2).forEachIndexed { idx, tab ->
                        M3eHomeTabButton(tab, m3eSlotEmphasis(currentSlot, idx + 3))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.M3eHomeTabButton(tab: MioHomeNavTabItem, emphasis: Float) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val scale by animateFloatAsState(
        targetValue = if (pressed && !instant) HomeBarPressScaleTab else 1f,
        animationSpec = if (instant) snap() else MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "m3eTabScale",
    )
    val tint = lerp(
        MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
        MaterialTheme.styleColors.colorScheme.onSecondaryContainer,
        emphasis,
    )
    Box(
        modifier = Modifier
            .weight(1f)
            .height(HomeBarTabTouchHeight)
            .testTag(tab.testTag)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, role = Role.Tab, onClick = tab.onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = LocalMioIconPack.current.resolve(tab.iconKey),
            contentDescription = tab.contentDescription,
            tint = tint,
            modifier = Modifier.size(HomeBarTabIconSize),
        )
    }
}

@Composable
private fun RowScope.M3eHomeCenterOrb(action: MioHomeNavCenterAction) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val instant = LocalReducedMotion.current ||
        LocalMioStyleKit.current.tokens.motion.paradigm == MotionParadigm.Instant
    val springSpec = if (instant) snap<Float>() else MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !instant) HomeBarPressScaleOrb else 1f,
        animationSpec = springSpec,
        label = "m3eOrbScale",
    )
    val morphProgress by animateFloatAsState(
        targetValue = if (pressed && !instant) 1f else 0f,
        animationSpec = springSpec,
        label = "m3eOrbMorph",
    )
    val orbMorph = remember { Morph(start = OrbRestPolygon, end = MaterialShapes.Cookie6Sided) }
    val orbShape = remember(orbMorph, morphProgress) {
        MorphPolygonShape(orbMorph, morphProgress.coerceIn(0f, 1f))
    }
    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(HomeBarOrbSize)
                .testTag(action.testTag)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(orbShape)
                .background(MaterialTheme.styleColors.colorScheme.primary)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = action.onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(action.iconKey),
                contentDescription = action.contentDescription,
                tint = MaterialTheme.styleColors.colorScheme.onPrimary,
                modifier = Modifier.size(HomeBarOrbIconSize),
            )
        }
    }
}

private class MorphPolygonShape(
    private val morph: Morph,
    private val progress: Float,
) : Shape {
    private val matrix = Matrix()

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = morph.toPath(progress = progress)
        matrix.reset()
        matrix.scale(size.width, size.height)
        path.transform(matrix)
        return Outline.Generic(path)
    }
}

private fun tabIndexToSlot(tabIndex: Int): Int =
    if (tabIndex <= 1) tabIndex.coerceAtLeast(0) else if (tabIndex == 2) 3 else 4

private fun pagePositionToM3eSlot(pos: Float): Float = pos.coerceIn(0f, 3f).let { c ->
    when {
        c <= 1f -> c
        c <= 2f -> 1f + (c - 1f) * 2f
        else -> 3f + (c - 2f)
    }
}

private fun m3eSlotEmphasis(displaySlot: Float, slotIndex: Int): Float =
    if (slotIndex == HomeBarCenterSlot) 0f else (1f - abs(displaySlot - slotIndex)).coerceIn(0f, 1f)

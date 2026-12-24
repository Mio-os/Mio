package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.ceil

internal val TopLevelFloatingBarTopSpacing = 8.dp
internal val TopLevelFloatingControlSize = Dimens.segmentTabActionSize
internal val TopLevelFloatingBarHeight = TopLevelFloatingBarTopSpacing + TopLevelFloatingControlSize + 8.dp
private val TopLevelFloatingTitleShiftY = 8.dp
private val TopLevelFloatingActionsPadH = 6.dp
private const val TopLevelTitlePillEnterStart = 0.35f

@Composable
internal fun topLevelLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(TopLevelFloatingControlSize, textHeight)
}

@Composable
internal fun TopLevelLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = topLevelLargeTitleHeight(),
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.textColors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.graphicsLayer {
                alpha = (1f - collapseProgress() * 1.4f).coerceIn(0f, 1f)
            },
        )
    }
}

// 顶层页签悬浮顶栏：标题胶囊常驻上树预建图层，滚动进度仅在绘制期 graphicsLayer 读取，零首帧冷挂载与重组
@Composable
internal fun TopLevelFloatingOverlayBar(
    title: String,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    glassBackdrop: Backdrop?,
    modifier: Modifier = Modifier,
) {
    val shiftPx = with(LocalDensity.current) { TopLevelFloatingTitleShiftY.toPx() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = TopLevelFloatingBarTopSpacing,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .heightIn(min = TopLevelFloatingControlSize)
                        .graphicsLayer {
                            val pillAlpha = ((collapseProgress() - TopLevelTitlePillEnterStart) /
                                (1f - TopLevelTitlePillEnterStart)).coerceIn(0f, 1f)
                            alpha = pillAlpha
                            translationY = (1f - pillAlpha) * shiftPx
                        }
                        .topLevelFloatingCapsule(glassBackdrop)
                        .padding(horizontal = Dimens.segmentTabTextPaddingH, vertical = Dimens.spacingXs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.textColors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        TopLevelFloatingActionsCapsule(
            glassBackdrop = glassBackdrop,
            topBarActions = topBarActions,
        )
    }
}

@Composable
private fun Modifier.topLevelFloatingCapsule(glassBackdrop: Backdrop?): Modifier {
    val surfaceEngine = LocalSurfaceEngine.current
    if (surfaceEngine.navUsesGlass) {
        return this.liquidGlassNavBar(backdrop = glassBackdrop)
    }
    val barStyle = surfaceEngine.surface(SurfaceSlot.BottomBar, null)
        .copy(elevation = Dimens.segmentTabElevation)
    return this.surface(barStyle, CircleShape)
}

@Composable
private fun TopLevelFloatingActionsCapsule(
    glassBackdrop: Backdrop?,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    SubcomposeLayout { constraints ->
        val controlPx = TopLevelFloatingControlSize.roundToPx()
        val padHPx = TopLevelFloatingActionsPadH.roundToPx()
        val maxContentWidth = (constraints.maxWidth - padHPx * 2).coerceAtLeast(0)
        val loose = Constraints(
            minWidth = 0,
            maxWidth = maxContentWidth,
            minHeight = 0,
            maxHeight = constraints.maxHeight,
        )
        val contentPlaceable = subcompose("top_actions") {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dimens.touchTargetMin) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = topBarActions,
                )
            }
        }.firstOrNull()?.measure(loose)
        if (contentPlaceable == null || contentPlaceable.width == 0 || contentPlaceable.height == 0) {
            return@SubcomposeLayout layout(0, 0) {}
        }
        val capsuleH = maxOf(controlPx, contentPlaceable.height).coerceAtMost(constraints.maxHeight)
        val capsuleW = if (contentPlaceable.width <= capsuleH) {
            capsuleH.coerceAtMost(constraints.maxWidth)
        } else {
            (contentPlaceable.width + padHPx * 2).coerceAtMost(constraints.maxWidth)
        }
        val bgPlaceable = subcompose("top_actions_bg") {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .topLevelFloatingCapsule(glassBackdrop),
            )
        }.first().measure(Constraints.fixed(capsuleW, capsuleH))
        layout(capsuleW, capsuleH) {
            bgPlaceable.placeRelative(0, 0)
            contentPlaceable.placeRelative(
                x = (capsuleW - contentPlaceable.width) / 2,
                y = (capsuleH - contentPlaceable.height) / 2,
            )
        }
    }
}

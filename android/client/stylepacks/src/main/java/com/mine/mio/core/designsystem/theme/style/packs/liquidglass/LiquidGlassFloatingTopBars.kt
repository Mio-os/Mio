package com.mine.mio.core.designsystem.theme.style.packs.liquidglass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.kyant.backdrop.Backdrop
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors
import kotlin.math.ceil

private val LgTopBarControlSize = 44.dp
private val LgTopBarBackIconSize = 20.dp
private val LgTopBarTopSpacing = 8.dp
private val LgTopBarBottomSpacing = 8.dp
private val LgTopBarCapsuleGap = 10.dp
private val LgTopBarTitlePaddingH = 12.dp
private val LgTopBarActionsPaddingH = 4.dp
private val LgTopLevelActionsPaddingH = 6.dp
private val LgTopBarTitleShiftY = 8.dp
private val LgLargeTitleStartPadding = 20.dp
private val LgLargeTitleBottomPadding = 6.dp
private val LgSettingsLargeTitleMinHeight = 44.dp
private const val LgLargeTitleFadeRate = 1.4f
private const val LgTitlePillEnterStart = 0.35f

internal val LiquidGlassSettingsFloatingTopBarHeight = LgTopBarTopSpacing + LgTopBarControlSize + LgTopBarBottomSpacing
internal val LiquidGlassTopLevelFloatingBarTopSpacing = LgTopBarTopSpacing
internal val LiquidGlassTopLevelFloatingBarHeight = LgTopBarTopSpacing + LgTopBarControlSize + LgTopBarBottomSpacing

@Composable
internal fun liquidGlassSettingsLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(LgSettingsLargeTitleMinHeight, textHeight + LgLargeTitleBottomPadding)
}

@Composable
internal fun liquidGlassTopLevelLargeTitleHeight(): Dp {
    val density = LocalDensity.current
    val lineHeight = MaterialTheme.typography.headlineMedium.lineHeight
    val textHeight = if (lineHeight.isSpecified) with(density) { ceil(lineHeight.toPx()).toDp() } else 0.dp
    return maxOf(LgTopBarControlSize, textHeight)
}

@Composable
private fun Modifier.liquidGlassFloatingCapsule(glassBackdrop: Backdrop?): Modifier {
    val kit = LocalMioStyleKit.current
    return this.then(
        kit.chromeRenderer.floatingNavChromeModifier(
            shape = kit.tokens.shapes.pill,
            glassBackdrop = glassBackdrop,
        ),
    )
}

@Composable
internal fun LiquidGlassSettingsFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    glassBackdrop: Backdrop?,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                top = LgTopBarTopSpacing,
            ),
        horizontalArrangement = Arrangement.spacedBy(LgTopBarCapsuleGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiquidGlassFloatingBackButton(onBack = onBack, glassBackdrop = glassBackdrop)
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                LiquidGlassFloatingTitleCapsule(
                    title = title,
                    collapseProgress = collapseProgress,
                    glassBackdrop = glassBackdrop,
                )
            }
        }
        LiquidGlassFloatingActionsCapsule(
            glassBackdrop = glassBackdrop,
            padH = LgTopBarActionsPaddingH,
            topBarActions = topBarActions,
        )
    }
}

@Composable
internal fun LiquidGlassSettingsFloatingLargeTitle(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = liquidGlassSettingsLargeTitleHeight(),
    startPadding: Dp = LgLargeTitleStartPadding,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.BottomStart,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = startPadding, bottom = LgLargeTitleBottomPadding)
                .graphicsLayer {
                    alpha = (1f - collapseProgress() * LgLargeTitleFadeRate).coerceIn(0f, 1f)
                },
        )
    }
}

@Composable
internal fun LiquidGlassTopLevelLargeTitleHeader(
    title: String,
    collapseProgress: () -> Float,
    height: Dp = liquidGlassTopLevelLargeTitleHeight(),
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
                alpha = (1f - collapseProgress() * LgLargeTitleFadeRate).coerceIn(0f, 1f)
            },
        )
    }
}

@Composable
internal fun LiquidGlassTopLevelFloatingOverlayBar(
    title: String,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    glassBackdrop: Backdrop?,
    modifier: Modifier = Modifier,
) {
    val shiftPx = with(LocalDensity.current) { LgTopBarTitleShiftY.toPx() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                top = LgTopBarTopSpacing,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LgTopBarCapsuleGap),
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .height(LgTopBarControlSize)
                        .graphicsLayer {
                            val pillAlpha = ((collapseProgress() - LgTitlePillEnterStart) /
                                (1f - LgTitlePillEnterStart)).coerceIn(0f, 1f)
                            alpha = pillAlpha
                            translationY = (1f - pillAlpha) * shiftPx
                        }
                        .liquidGlassFloatingCapsule(glassBackdrop)
                        .padding(horizontal = LgTopBarTitlePaddingH),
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
        LiquidGlassFloatingActionsCapsule(
            glassBackdrop = glassBackdrop,
            padH = LgTopLevelActionsPaddingH,
            topBarActions = topBarActions,
        )
    }
}

@Composable
private fun LiquidGlassFloatingBackButton(
    onBack: () -> Unit,
    glassBackdrop: Backdrop?,
) {
    val isForeground = LocalNavForeground.current
    Box(
        modifier = Modifier
            .size(LgTopBarControlSize)
            .liquidGlassFloatingCapsule(glassBackdrop),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(LocalMioStyleKit.current.tokens.shapes.pill)
                .clickable(role = Role.Button, onClick = { if (isForeground) onBack() }),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                contentDescription = stringResource(R.string.settings_back),
                modifier = Modifier.size(LgTopBarBackIconSize),
                tint = MaterialTheme.styleColors.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun LiquidGlassFloatingTitleCapsule(
    title: String,
    collapseProgress: () -> Float,
    glassBackdrop: Backdrop?,
) {
    val shiftPx = with(LocalDensity.current) { LgTopBarTitleShiftY.toPx() }
    Box(
        modifier = Modifier
            .height(LgTopBarControlSize)
            .graphicsLayer {
                val pillAlpha = ((collapseProgress() - LgTitlePillEnterStart) / (1f - LgTitlePillEnterStart))
                    .coerceIn(0f, 1f)
                alpha = pillAlpha
                translationY = (1f - pillAlpha) * shiftPx
            }
            .liquidGlassFloatingCapsule(glassBackdrop)
            .padding(horizontal = LgTopBarTitlePaddingH),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.styleColors.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LiquidGlassFloatingActionsCapsule(
    glassBackdrop: Backdrop?,
    padH: Dp,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    SubcomposeLayout { constraints ->
        val controlPx = LgTopBarControlSize.roundToPx()
        val padHPx = padH.roundToPx()
        val maxContentWidth = (constraints.maxWidth - padHPx * 2).coerceAtLeast(0)
        val loose = Constraints(
            minWidth = 0,
            maxWidth = maxContentWidth,
            minHeight = 0,
            maxHeight = controlPx,
        )
        val contentPlaceable = subcompose("lg_actions") {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    content = topBarActions,
                )
            }
        }.firstOrNull()?.measure(loose)
        if (contentPlaceable == null || contentPlaceable.width == 0 || contentPlaceable.height == 0) {
            return@SubcomposeLayout layout(0, 0) {}
        }
        val capsuleH = controlPx
        val capsuleW = if (contentPlaceable.width <= capsuleH) {
            capsuleH.coerceAtMost(constraints.maxWidth)
        } else {
            (contentPlaceable.width + padHPx * 2).coerceAtMost(constraints.maxWidth)
        }
        val bgPlaceable = subcompose("lg_actions_bg") {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .liquidGlassFloatingCapsule(glassBackdrop),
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

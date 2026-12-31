package com.mine.mio.core.designsystem.theme.style.packs.original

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
import com.mine.mio.core.designsystem.R
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

internal val OriginalFloatingControlSize = 44.dp
internal val OriginalFloatingTopSpacing = 8.dp
internal val OriginalFloatingBottomSpacing = 8.dp
internal val OriginalFloatingCapsuleGap = 8.dp
private val OriginalFloatingBackIconSize = 20.dp
private val OriginalFloatingTitlePadH = 14.dp
private val OriginalFloatingActionsPadH = 4.dp
private val OriginalTopLevelActionsPadH = 6.dp
private val OriginalFloatingTitleShiftY = 8.dp
private const val OriginalTitlePillEnterStart = 0.35f

@Composable
internal fun OriginalSettingsFloatingTopBar(
    title: String,
    onBack: () -> Unit,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val isForeground = LocalNavForeground.current
    val shiftPx = with(LocalDensity.current) { OriginalFloatingTitleShiftY.toPx() }
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                top = OriginalFloatingTopSpacing,
            ),
        horizontalArrangement = Arrangement.spacedBy(OriginalFloatingCapsuleGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(OriginalFloatingControlSize)
                .then(OriginalPageChromeRenderer.floatingNavChromeModifier(pillShape, null)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(pillShape)
                    .clickable(role = Role.Button, onClick = { if (isForeground) onBack() }),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LocalMioIconPack.current.resolve(MioIconKey.Back),
                    contentDescription = stringResource(R.string.settings_back),
                    modifier = Modifier.size(OriginalFloatingBackIconSize),
                    tint = MaterialTheme.styleColors.colorScheme.onSurface,
                )
            }
        }
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .height(OriginalFloatingControlSize)
                        .graphicsLayer {
                            val pillAlpha = ((collapseProgress() - OriginalTitlePillEnterStart) / (1f - OriginalTitlePillEnterStart))
                                .coerceIn(0f, 1f)
                            alpha = pillAlpha
                            translationY = (1f - pillAlpha) * shiftPx
                        }
                        .then(OriginalPageChromeRenderer.floatingNavChromeModifier(pillShape, null))
                        .padding(horizontal = OriginalFloatingTitlePadH),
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
        }
        OriginalFloatingActionsCapsule(
            horizontalPad = OriginalFloatingActionsPadH,
            topBarActions = topBarActions,
        )
    }
}

@Composable
internal fun OriginalTopLevelFloatingOverlayBar(
    title: String,
    collapseProgress: () -> Float,
    topBarActions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val shiftPx = with(LocalDensity.current) { OriginalFloatingTitleShiftY.toPx() }
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(
                start = MaterialTheme.mioSpacing.pageSideInset,
                end = MaterialTheme.mioSpacing.pageSideInset,
                top = OriginalFloatingTopSpacing,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(OriginalFloatingCapsuleGap),
    ) {
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (title.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .height(OriginalFloatingControlSize)
                        .graphicsLayer {
                            val pillAlpha = ((collapseProgress() - OriginalTitlePillEnterStart) / (1f - OriginalTitlePillEnterStart))
                                .coerceIn(0f, 1f)
                            alpha = pillAlpha
                            translationY = (1f - pillAlpha) * shiftPx
                        }
                        .then(OriginalPageChromeRenderer.floatingNavChromeModifier(pillShape, null))
                        .padding(horizontal = OriginalFloatingTitlePadH),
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
        OriginalFloatingActionsCapsule(
            horizontalPad = OriginalTopLevelActionsPadH,
            topBarActions = topBarActions,
        )
    }
}

@Composable
private fun OriginalFloatingActionsCapsule(
    horizontalPad: Dp,
    topBarActions: @Composable RowScope.() -> Unit,
) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    SubcomposeLayout { constraints ->
        val controlPx = OriginalFloatingControlSize.roundToPx()
        val padHPx = horizontalPad.roundToPx()
        val maxContentWidth = (constraints.maxWidth - padHPx * 2).coerceAtLeast(0)
        val loose = Constraints(
            minWidth = 0,
            maxWidth = maxContentWidth,
            minHeight = 0,
            maxHeight = controlPx,
        )
        val contentPlaceable = subcompose("actions") {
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
        val bgPlaceable = subcompose("bg") {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(OriginalPageChromeRenderer.floatingNavChromeModifier(pillShape, null)),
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

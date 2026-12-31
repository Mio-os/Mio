package com.mine.mio.core.designsystem.theme.style.packs.neumorphism.composite

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.motion.LocalReducedMotion
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.mioDurationMillis
import com.mine.mio.core.designsystem.theme.style.packs.neumorphism.NeumorphismEtchedSeam
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val NeuBadgeCorner = 10.dp
private val NeuBadgePadH = 8.dp
private val NeuBadgePadV = 2.dp
private val NeuPillBadgePadH = 8.dp
private val NeuBannerCorner = 15.dp
private val NeuBannerActionCorner = 10.dp
private val NeuBannerActionPadH = 8.dp
private val NeuBannerActionPadV = 4.dp

private val NeuCornerCountFontSize = 10.sp
private val NeuCornerCountLineHeight = 10.sp
private val NeuCornerCountOffsetX = 9.5.dp
private val NeuCornerCountOffsetY = (-9.5).dp

private const val NeuShimmerSweepMillis = 1500
private const val NeuShimmerBandFraction = 0.55f
private const val NeuShimmerHighlightAlpha = 0.24f

private val NeuSkeletonTitleHeight = 14.dp
private val NeuSkeletonSubtitleHeight = 10.dp
private val NeuSkeletonLineGap = 8.dp
private val NeuSkeletonIconSize = 40.dp
private val NeuSkeletonTrailingSize = 20.dp
private val NeuSkeletonCardPadH = 16.dp
private val NeuSkeletonCardPadV = 12.dp
private val NeuSkeletonCardGap = 14.dp
private val NeuSkeletonGroupTitleStart = 12.dp
private val NeuSkeletonGroupTitleV = 8.dp
private val NeuSkeletonGroupTitleWidth = 76.dp
private val NeuSkeletonGroupTitleHeight = 12.dp
private val NeuSkeletonGroupRowHeight = 56.dp
private val NeuSkeletonGroupTrailingW = 52.dp
private val NeuSkeletonGroupTrailingH = 24.dp
private val NeuSkeletonBarCorner = 6.dp
private val NeuTitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val NeuSubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

@Composable
internal fun NeumorphismBadgeImpl(
    text: String,
    modifier: Modifier,
    pill: Boolean,
    banner: Boolean,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    val engine = LocalSurfaceEngine.current
    val shapes = LocalMioStyleKit.current.shapes
    val textColor = engine.badgeContentColor()
    if (banner || actionLabel != null) {
        val bannerShape = shapes.shapeFor(NeuBannerCorner)
        val chipShape = shapes.shapeFor(NeuBannerActionCorner)
        Row(
            modifier = modifier
                .surface(engine.surface(SurfaceSlot.Badge, null), bannerShape)
                .clip(bannerShape)
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = textColor,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    modifier = Modifier
                        .clip(chipShape)
                        .clickable(onClick = onAction)
                        .padding(horizontal = NeuBannerActionPadH, vertical = NeuBannerActionPadV),
                )
            }
        }
        return
    }
    val badgeShape = if (pill) LocalMioStyleKit.current.tokens.shapes.pill else shapes.shapeFor(NeuBadgeCorner)
    val padH = if (pill) NeuPillBadgePadH else NeuBadgePadH
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
            .padding(horizontal = padH, vertical = NeuBadgePadV),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun NeumorphismCornerCountBadgeImpl(
    count: Int,
    modifier: Modifier,
    color: Color,
) {
    if (count <= 0) return
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.textColors.link else color
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = NeuCornerCountFontSize,
            lineHeight = NeuCornerCountLineHeight,
            fontWeight = FontWeight.SemiBold,
        ),
        color = resolvedColor,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .wrapContentSize(unbounded = true)
            .offset(x = NeuCornerCountOffsetX, y = NeuCornerCountOffsetY),
    )
}

@Composable
internal fun NeumorphismShimmerBoxImpl(
    modifier: Modifier,
    shape: Shape?,
) {
    val resolvedShape = shape ?: MaterialTheme.shapes.medium
    val sweepDurationMs = mioDurationMillis(NeuShimmerSweepMillis)
    val animate = !LocalReducedMotion.current && LocalNavForeground.current && sweepDurationMs > 0
    val progressState = if (animate) {
        val transition = rememberInfiniteTransition(label = "neuShimmer")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(sweepDurationMs, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "shimmerProgress",
        )
    } else {
        null
    }
    val scheme = MaterialTheme.styleColors.colorScheme
    val base = scheme.surfaceContainerHighest
    val highlight = scheme.surfaceBright
    val brushColors = remember(highlight) {
        listOf(Color.Transparent, highlight.copy(alpha = NeuShimmerHighlightAlpha), Color.Transparent)
    }
    Box(
        modifier = modifier
            .clip(resolvedShape)
            .drawBehind { drawRect(base) }
            .then(
                if (progressState != null) {
                    Modifier.drawWithCache {
                        val band = size.width * NeuShimmerBandFraction
                        val unitBrush = Brush.linearGradient(
                            colors = brushColors,
                            start = Offset(0f, size.height),
                            end = Offset(band, 0f),
                        )
                        onDrawBehind {
                            val start = progressState.value * (size.width + band) - band
                            translate(left = start) {
                                drawRect(brush = unitBrush, size = Size(band, size.height))
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
internal fun NeumorphismEntityCardSkeletonListImpl(
    modifier: Modifier,
    count: Int,
    grouped: Boolean,
    showSubtitle: Boolean,
    scrollable: Boolean,
    contentPadding: PaddingValues,
) {
    val spacing = MaterialTheme.mioSpacing.m
    val containerMod = modifier
        .fillMaxWidth()
        .testTag(LOADABLE_SKELETON_TAG)
        .then(
            if (scrollable) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = LocalSettingsTabsTopInset.current, bottom = MaterialTheme.mioBaselines.segmentTabClearance)
            } else {
                Modifier
            },
        )
        .padding(contentPadding)

    Column(modifier = containerMod, verticalArrangement = Arrangement.spacedBy(spacing)) {
        val kit = LocalMioStyleKit.current
        val shapes = kit.shapes
        val barShape = shapes.shapeFor(NeuSkeletonBarCorner)
        val avatarShape = kit.tokens.shapes.avatar
        val pillShape = kit.tokens.shapes.pill
        val cardShape = if (grouped) shapes.shapeFor(shapes.groupOuterCorner) else kit.tokens.shapes.container
        repeat(count) { index ->
            val titleFraction = NeuTitleWidthFractions[index % NeuTitleWidthFractions.size]
            val subtitleFraction = NeuSubtitleWidthFractions[index % NeuSubtitleWidthFractions.size]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), cardShape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = NeuSkeletonCardPadH, vertical = NeuSkeletonCardPadV),
                    horizontalArrangement = Arrangement.spacedBy(NeuSkeletonCardGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NeumorphismShimmerBoxImpl(modifier = Modifier.size(NeuSkeletonIconSize), shape = avatarShape)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(NeuSkeletonLineGap),
                    ) {
                        NeumorphismShimmerBoxImpl(
                            modifier = Modifier.fillMaxWidth(titleFraction).height(NeuSkeletonTitleHeight),
                            shape = barShape,
                        )
                        if (showSubtitle) {
                            NeumorphismShimmerBoxImpl(
                                modifier = Modifier.fillMaxWidth(subtitleFraction).height(NeuSkeletonSubtitleHeight),
                                shape = barShape,
                            )
                        }
                    }
                    NeumorphismShimmerBoxImpl(modifier = Modifier.size(NeuSkeletonTrailingSize), shape = pillShape)
                }
            }
        }
    }
}

@Composable
internal fun NeumorphismCardGroupSkeletonImpl(
    modifier: Modifier,
    groups: Int,
    rowsPerGroup: Int,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag(LOADABLE_SKELETON_TAG),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        val kit = LocalMioStyleKit.current
        val shapes = kit.shapes
        val barShape = shapes.shapeFor(NeuSkeletonBarCorner)
        val shellShape = kit.tokens.shapes.container
        val shellStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)
        repeat(groups) { groupIndex ->
            Column(modifier = Modifier.fillMaxWidth()) {
                NeumorphismShimmerBoxImpl(
                    modifier = Modifier
                        .padding(start = NeuSkeletonGroupTitleStart, top = NeuSkeletonGroupTitleV, bottom = NeuSkeletonGroupTitleV)
                        .width(NeuSkeletonGroupTitleWidth)
                        .height(NeuSkeletonGroupTitleHeight),
                    shape = barShape,
                )
                Box(modifier = Modifier.fillMaxWidth().surface(shellStyle, shellShape)) {
                    Column(modifier = Modifier.fillMaxWidth().clip(shellShape)) {
                        repeat(rowsPerGroup) { rowIndex ->
                            val titleFraction = NeuTitleWidthFractions[(groupIndex + rowIndex) % NeuTitleWidthFractions.size]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(NeuSkeletonGroupRowHeight)
                                    .padding(horizontal = NeuSkeletonCardPadH),
                                horizontalArrangement = Arrangement.spacedBy(NeuSkeletonCardGap),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    NeumorphismShimmerBoxImpl(
                                        modifier = Modifier.fillMaxWidth(titleFraction).height(NeuSkeletonTitleHeight),
                                        shape = barShape,
                                    )
                                }
                                Spacer(Modifier.width(MaterialTheme.mioSpacing.m))
                                NeumorphismShimmerBoxImpl(
                                    modifier = Modifier.width(NeuSkeletonGroupTrailingW).height(NeuSkeletonGroupTrailingH),
                                    shape = kit.tokens.shapes.pill,
                                )
                            }
                            if (rowIndex != rowsPerGroup - 1) {
                                NeumorphismEtchedSeam()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NeumorphismInsetCapsuleImpl(
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val pillShape = LocalMioStyleKit.current.tokens.shapes.pill
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), pillShape)
            .clip(pillShape),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.mioSpacing.l, vertical = MaterialTheme.mioSpacing.s),
            content = content,
        )
    }
}

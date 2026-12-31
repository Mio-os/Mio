package com.mine.mio.core.designsystem.theme.style.packs.m3e.composite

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
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val M3eBadgeCorner = 8.dp
private val M3eBadgePadH = 8.dp
private val M3eBadgePadV = 2.dp
private val M3ePillBadgePadH = 8.dp
private val M3eBannerCorner = 16.dp
private val M3eBannerActionCorner = 10.dp
private val M3eBannerActionPadH = 8.dp
private val M3eBannerActionPadV = 4.dp

private val M3eCornerCountFontSize = 10.sp
private val M3eCornerCountLineHeight = 10.sp
private val M3eCornerCountOffsetX = 9.5.dp
private val M3eCornerCountOffsetY = (-9.5).dp

private const val M3eShimmerSweepMillis = 1400
private const val M3eShimmerBandFraction = 0.6f
private const val M3eShimmerHighlightAlpha = 0.28f

private val M3eSkeletonTitleHeight = 14.dp
private val M3eSkeletonSubtitleHeight = 10.dp
private val M3eSkeletonLineGap = 8.dp
private val M3eSkeletonIconSize = 40.dp
private val M3eSkeletonTrailingSize = 20.dp
private val M3eSkeletonCardPadH = 16.dp
private val M3eSkeletonCardPadV = 12.dp
private val M3eSkeletonCardGap = 14.dp
private val M3eSkeletonGroupTitleStart = 12.dp
private val M3eSkeletonGroupTitleV = 8.dp
private val M3eSkeletonGroupTitleWidth = 76.dp
private val M3eSkeletonGroupTitleHeight = 12.dp
private val M3eSkeletonGroupRowHeight = 56.dp
private val M3eSkeletonGroupTrailingW = 52.dp
private val M3eSkeletonGroupTrailingH = 24.dp
private val M3eSkeletonBarCorner = 6.dp
private val M3eTitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val M3eSubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

@Composable
internal fun M3eBadgeImpl(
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
        val bannerShape = shapes.shapeFor(M3eBannerCorner)
        val chipShape = shapes.shapeFor(M3eBannerActionCorner)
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
                        .padding(horizontal = M3eBannerActionPadH, vertical = M3eBannerActionPadV),
                )
            }
        }
        return
    }
    val badgeShape = if (pill) LocalMioStyleKit.current.tokens.shapes.pill else shapes.shapeFor(M3eBadgeCorner)
    val padH = if (pill) M3ePillBadgePadH else M3eBadgePadH
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), badgeShape)
            .padding(horizontal = padH, vertical = M3eBadgePadV),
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
internal fun M3eCornerCountBadgeImpl(
    count: Int,
    modifier: Modifier,
    color: Color,
) {
    if (count <= 0) return
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.textColors.link else color
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = M3eCornerCountFontSize,
            lineHeight = M3eCornerCountLineHeight,
            fontWeight = FontWeight.SemiBold,
        ),
        color = resolvedColor,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .wrapContentSize(unbounded = true)
            .offset(x = M3eCornerCountOffsetX, y = M3eCornerCountOffsetY),
    )
}

@Composable
internal fun M3eShimmerBoxImpl(
    modifier: Modifier,
    shape: Shape?,
) {
    val resolvedShape = shape ?: MaterialTheme.shapes.medium
    val sweepDurationMs = mioDurationMillis(M3eShimmerSweepMillis)
    val animate = !LocalReducedMotion.current && LocalNavForeground.current && sweepDurationMs > 0
    val progressState = if (animate) {
        val transition = rememberInfiniteTransition(label = "m3eShimmer")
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
        listOf(Color.Transparent, highlight.copy(alpha = M3eShimmerHighlightAlpha), Color.Transparent)
    }
    Box(
        modifier = modifier
            .clip(resolvedShape)
            .drawBehind { drawRect(base) }
            .then(
                if (progressState != null) {
                    Modifier.drawWithCache {
                        val band = size.width * M3eShimmerBandFraction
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
internal fun M3eEntityCardSkeletonListImpl(
    modifier: Modifier,
    count: Int,
    grouped: Boolean,
    showSubtitle: Boolean,
    scrollable: Boolean,
    contentPadding: PaddingValues,
) {
    val spacing = if (grouped) MaterialTheme.mioShapes.groupItemSpacing else MaterialTheme.mioSpacing.s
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
        val barShape = shapes.shapeFor(M3eSkeletonBarCorner)
        val avatarShape = kit.tokens.shapes.avatar
        val pillShape = kit.tokens.shapes.pill
        repeat(count) { index ->
            val isFirst = index == 0
            val isLast = index == count - 1
            val shape = if (!grouped) {
                MaterialTheme.shapes.medium
            } else {
                shapes.shapeFor(
                    topStart = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                    topEnd = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                    bottomEnd = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                    bottomStart = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                )
            }
            val titleFraction = M3eTitleWidthFractions[index % M3eTitleWidthFractions.size]
            val subtitleFraction = M3eSubtitleWidthFractions[index % M3eSubtitleWidthFractions.size]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = M3eSkeletonCardPadH, vertical = M3eSkeletonCardPadV),
                    horizontalArrangement = Arrangement.spacedBy(M3eSkeletonCardGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    M3eShimmerBoxImpl(modifier = Modifier.size(M3eSkeletonIconSize), shape = avatarShape)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(M3eSkeletonLineGap),
                    ) {
                        M3eShimmerBoxImpl(
                            modifier = Modifier.fillMaxWidth(titleFraction).height(M3eSkeletonTitleHeight),
                            shape = barShape,
                        )
                        if (showSubtitle) {
                            M3eShimmerBoxImpl(
                                modifier = Modifier.fillMaxWidth(subtitleFraction).height(M3eSkeletonSubtitleHeight),
                                shape = barShape,
                            )
                        }
                    }
                    M3eShimmerBoxImpl(modifier = Modifier.size(M3eSkeletonTrailingSize), shape = pillShape)
                }
            }
        }
    }
}

@Composable
internal fun M3eCardGroupSkeletonImpl(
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
        val barShape = shapes.shapeFor(M3eSkeletonBarCorner)
        repeat(groups) { groupIndex ->
            Column(modifier = Modifier.fillMaxWidth()) {
                M3eShimmerBoxImpl(
                    modifier = Modifier
                        .padding(start = M3eSkeletonGroupTitleStart, top = M3eSkeletonGroupTitleV, bottom = M3eSkeletonGroupTitleV)
                        .width(M3eSkeletonGroupTitleWidth)
                        .height(M3eSkeletonGroupTitleHeight),
                    shape = barShape,
                )
                Column(verticalArrangement = Arrangement.spacedBy(shapes.groupItemSpacing)) {
                    repeat(rowsPerGroup) { rowIndex ->
                        val isFirst = rowIndex == 0
                        val isLast = rowIndex == rowsPerGroup - 1
                        val shape = shapes.shapeFor(
                            topStart = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            topEnd = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            bottomEnd = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            bottomStart = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                        )
                        val titleFraction = M3eTitleWidthFractions[(groupIndex + rowIndex) % M3eTitleWidthFractions.size]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(M3eSkeletonGroupRowHeight)
                                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
                                .padding(horizontal = M3eSkeletonCardPadH),
                            horizontalArrangement = Arrangement.spacedBy(M3eSkeletonCardGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                M3eShimmerBoxImpl(
                                    modifier = Modifier.fillMaxWidth(titleFraction).height(M3eSkeletonTitleHeight),
                                    shape = barShape,
                                )
                            }
                            Spacer(Modifier.width(MaterialTheme.mioSpacing.m))
                            M3eShimmerBoxImpl(
                                modifier = Modifier.width(M3eSkeletonGroupTrailingW).height(M3eSkeletonGroupTrailingH),
                                shape = kit.tokens.shapes.pill,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun M3eInsetCapsuleImpl(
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

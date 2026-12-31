package com.mine.mio.core.designsystem.theme.style.packs.debug.brutalist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mine.mio.core.designsystem.component.LOADABLE_SKELETON_TAG
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.packs.debug.currentBrutalistBorderWidth
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val BrutalistBadgePadH = 8.dp
private val BrutalistBadgePadV = 3.dp
private val BrutalistBannerActionPadH = 8.dp
private val BrutalistBannerActionPadV = 4.dp
private val BrutalistBannerActionBorder = 1.dp

private val BrutalistCornerCountFontSize = 10.sp
private val BrutalistCornerCountLineHeight = 10.sp
private val BrutalistCornerCountOffsetX = 9.5.dp
private val BrutalistCornerCountOffsetY = (-9.5).dp

private val BrutalistSkeletonTitleHeight = 14.dp
private val BrutalistSkeletonSubtitleHeight = 10.dp
private val BrutalistSkeletonLineGap = 8.dp
private val BrutalistSkeletonIconSize = 40.dp
private val BrutalistSkeletonTrailingSize = 20.dp
private val BrutalistSkeletonCardPadH = 16.dp
private val BrutalistSkeletonCardPadV = 12.dp
private val BrutalistSkeletonCardGap = 14.dp
private val BrutalistSkeletonGroupTitleStart = 4.dp
private val BrutalistSkeletonGroupTitleV = 8.dp
private val BrutalistSkeletonGroupTitleWidth = 76.dp
private val BrutalistSkeletonGroupTitleHeight = 12.dp
private val BrutalistSkeletonGroupRowHeight = 56.dp
private val BrutalistSkeletonGroupTrailingW = 52.dp
private val BrutalistSkeletonGroupTrailingH = 24.dp
private val BrutalistTitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val BrutalistSubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

@Composable
internal fun DevBrutalistBadgeImpl(
    text: String,
    modifier: Modifier,
    @Suppress("UNUSED_PARAMETER") pill: Boolean,
    banner: Boolean,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    val engine = LocalSurfaceEngine.current
    val textColor = engine.badgeContentColor()
    val borderColor = engine.dividerColor()
    if (banner || actionLabel != null) {
        Row(
            modifier = modifier
                .surface(engine.surface(SurfaceSlot.Badge, null), RectangleShape, hazeState = null)
                .padding(horizontal = MaterialTheme.mioSpacing.m, vertical = MaterialTheme.mioSpacing.s),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = textColor,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = textColor,
                    modifier = Modifier
                        .border(BrutalistBannerActionBorder, borderColor, RectangleShape)
                        .clickable(onClick = onAction)
                        .padding(horizontal = BrutalistBannerActionPadH, vertical = BrutalistBannerActionPadV),
                )
            }
        }
        return
    }
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), RectangleShape, hazeState = null)
            .padding(horizontal = BrutalistBadgePadH, vertical = BrutalistBadgePadV),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun DevBrutalistCornerCountBadgeImpl(
    count: Int,
    modifier: Modifier,
    color: Color,
) {
    if (count <= 0) return
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.textColors.link else color
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = BrutalistCornerCountFontSize,
            lineHeight = BrutalistCornerCountLineHeight,
            fontWeight = FontWeight.Bold,
        ),
        color = resolvedColor,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .wrapContentSize(unbounded = true)
            .offset(x = BrutalistCornerCountOffsetX, y = BrutalistCornerCountOffsetY),
    )
}

@Composable
internal fun DevBrutalistShimmerBoxImpl(modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    val borderColor = LocalSurfaceEngine.current.dividerColor()
    val stroke = minOf(currentBrutalistBorderWidth(), BrutalistBannerActionBorder)
    Box(
        modifier = modifier
            .background(scheme.surfaceVariant, RectangleShape)
            .border(stroke, borderColor, RectangleShape),
    )
}

@Composable
internal fun DevBrutalistEntityCardSkeletonListImpl(
    modifier: Modifier,
    count: Int,
    grouped: Boolean,
    showSubtitle: Boolean,
    scrollable: Boolean,
    contentPadding: PaddingValues,
) {
    val spacing = if (grouped) MaterialTheme.mioSpacing.s else MaterialTheme.mioSpacing.s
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
        val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)
        repeat(count) { index ->
            val titleFraction = BrutalistTitleWidthFractions[index % BrutalistTitleWidthFractions.size]
            val subtitleFraction = BrutalistSubtitleWidthFractions[index % BrutalistSubtitleWidthFractions.size]
            Box(modifier = Modifier.fillMaxWidth().surface(cardStyle, RectangleShape, hazeState = null)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = BrutalistSkeletonCardPadH, vertical = BrutalistSkeletonCardPadV),
                    horizontalArrangement = Arrangement.spacedBy(BrutalistSkeletonCardGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DevBrutalistShimmerBoxImpl(modifier = Modifier.size(BrutalistSkeletonIconSize))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(BrutalistSkeletonLineGap),
                    ) {
                        DevBrutalistShimmerBoxImpl(
                            modifier = Modifier.fillMaxWidth(titleFraction).height(BrutalistSkeletonTitleHeight),
                        )
                        if (showSubtitle) {
                            DevBrutalistShimmerBoxImpl(
                                modifier = Modifier.fillMaxWidth(subtitleFraction).height(BrutalistSkeletonSubtitleHeight),
                            )
                        }
                    }
                    DevBrutalistShimmerBoxImpl(modifier = Modifier.size(BrutalistSkeletonTrailingSize))
                }
            }
        }
    }
}

@Composable
internal fun DevBrutalistCardGroupSkeletonImpl(
    modifier: Modifier,
    groups: Int,
    rowsPerGroup: Int,
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag(LOADABLE_SKELETON_TAG),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.l),
    ) {
        val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)
        val borderColor = LocalSurfaceEngine.current.dividerColor()
        val borderWidth = currentBrutalistBorderWidth()
        repeat(groups) { groupIndex ->
            Column(modifier = Modifier.fillMaxWidth()) {
                DevBrutalistShimmerBoxImpl(
                    modifier = Modifier
                        .padding(
                            start = BrutalistSkeletonGroupTitleStart,
                            top = BrutalistSkeletonGroupTitleV,
                            bottom = BrutalistSkeletonGroupTitleV,
                        )
                        .width(BrutalistSkeletonGroupTitleWidth)
                        .height(BrutalistSkeletonGroupTitleHeight),
                )
                Column(modifier = Modifier.fillMaxWidth().surface(cardStyle, RectangleShape, hazeState = null)) {
                    repeat(rowsPerGroup) { rowIndex ->
                        if (rowIndex > 0) {
                            Box(modifier = Modifier.fillMaxWidth().height(borderWidth).background(borderColor))
                        }
                        val titleFraction = BrutalistTitleWidthFractions[(groupIndex + rowIndex) % BrutalistTitleWidthFractions.size]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(BrutalistSkeletonGroupRowHeight)
                                .padding(horizontal = BrutalistSkeletonCardPadH),
                            horizontalArrangement = Arrangement.spacedBy(BrutalistSkeletonCardGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                DevBrutalistShimmerBoxImpl(
                                    modifier = Modifier.fillMaxWidth(titleFraction).height(BrutalistSkeletonTitleHeight),
                                )
                            }
                            Spacer(Modifier.width(MaterialTheme.mioSpacing.m))
                            DevBrutalistShimmerBoxImpl(
                                modifier = Modifier.width(BrutalistSkeletonGroupTrailingW).height(BrutalistSkeletonGroupTrailingH),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DevBrutalistInsetCapsuleImpl(
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.ControlInset, null), RectangleShape, hazeState = null),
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

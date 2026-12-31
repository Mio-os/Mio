package com.mine.mio.core.designsystem.theme.style.packs.debug.eink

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
import com.mine.mio.core.designsystem.theme.style.packs.debug.EinkLineThickness
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.designsystem.theme.textColors

private val EinkBadgePadH = 8.dp
private val EinkBadgePadV = 2.dp
private val EinkBannerActionPadH = 8.dp
private val EinkBannerActionPadV = 4.dp

private val EinkCornerCountFontSize = 10.sp
private val EinkCornerCountLineHeight = 10.sp
private val EinkCornerCountOffsetX = 9.5.dp
private val EinkCornerCountOffsetY = (-9.5).dp

private val EinkSkeletonTitleHeight = 14.dp
private val EinkSkeletonSubtitleHeight = 10.dp
private val EinkSkeletonLineGap = 8.dp
private val EinkSkeletonIconSize = 40.dp
private val EinkSkeletonTrailingSize = 20.dp
private val EinkSkeletonCardPadH = 16.dp
private val EinkSkeletonCardPadV = 12.dp
private val EinkSkeletonCardGap = 14.dp
private val EinkSkeletonGroupTitleStart = 4.dp
private val EinkSkeletonGroupTitleV = 8.dp
private val EinkSkeletonGroupTitleWidth = 76.dp
private val EinkSkeletonGroupTitleHeight = 12.dp
private val EinkSkeletonGroupRowHeight = 56.dp
private val EinkSkeletonGroupTrailingW = 52.dp
private val EinkSkeletonGroupTrailingH = 24.dp
private val EinkTitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val EinkSubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

@Composable
internal fun DevEinkBadgeImpl(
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
                        .border(EinkLineThickness, borderColor, RectangleShape)
                        .clickable(onClick = onAction)
                        .padding(horizontal = EinkBannerActionPadH, vertical = EinkBannerActionPadV),
                )
            }
        }
        return
    }
    Box(
        modifier = modifier
            .surface(engine.surface(SurfaceSlot.Badge, null), RectangleShape, hazeState = null)
            .padding(horizontal = EinkBadgePadH, vertical = EinkBadgePadV),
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
internal fun DevEinkCornerCountBadgeImpl(
    count: Int,
    modifier: Modifier,
    color: Color,
) {
    if (count <= 0) return
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.textColors.primary else color
    Text(
        text = count.toString(),
        style = TextStyle(
            fontSize = EinkCornerCountFontSize,
            lineHeight = EinkCornerCountLineHeight,
            fontWeight = FontWeight.SemiBold,
        ),
        color = resolvedColor,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .wrapContentSize(unbounded = true)
            .offset(x = EinkCornerCountOffsetX, y = EinkCornerCountOffsetY),
    )
}

@Composable
internal fun DevEinkShimmerBoxImpl(modifier: Modifier) {
    val scheme = MaterialTheme.styleColors.colorScheme
    Box(
        modifier = modifier
            .background(scheme.surfaceVariant, RectangleShape)
            .border(EinkLineThickness, scheme.outline, RectangleShape),
    )
}

@Composable
internal fun DevEinkEntityCardSkeletonListImpl(
    modifier: Modifier,
    count: Int,
    @Suppress("UNUSED_PARAMETER") grouped: Boolean,
    showSubtitle: Boolean,
    scrollable: Boolean,
    contentPadding: PaddingValues,
) {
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

    Column(modifier = containerMod, verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.xs)) {
        val cardStyle = LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null)
        repeat(count) { index ->
            val titleFraction = EinkTitleWidthFractions[index % EinkTitleWidthFractions.size]
            val subtitleFraction = EinkSubtitleWidthFractions[index % EinkSubtitleWidthFractions.size]
            Box(modifier = Modifier.fillMaxWidth().surface(cardStyle, RectangleShape, hazeState = null)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = EinkSkeletonCardPadH, vertical = EinkSkeletonCardPadV),
                    horizontalArrangement = Arrangement.spacedBy(EinkSkeletonCardGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DevEinkShimmerBoxImpl(modifier = Modifier.size(EinkSkeletonIconSize))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(EinkSkeletonLineGap),
                    ) {
                        DevEinkShimmerBoxImpl(
                            modifier = Modifier.fillMaxWidth(titleFraction).height(EinkSkeletonTitleHeight),
                        )
                        if (showSubtitle) {
                            DevEinkShimmerBoxImpl(
                                modifier = Modifier.fillMaxWidth(subtitleFraction).height(EinkSkeletonSubtitleHeight),
                            )
                        }
                    }
                    DevEinkShimmerBoxImpl(modifier = Modifier.size(EinkSkeletonTrailingSize))
                }
            }
        }
    }
}

@Composable
internal fun DevEinkCardGroupSkeletonImpl(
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
        repeat(groups) { groupIndex ->
            Column(modifier = Modifier.fillMaxWidth()) {
                DevEinkShimmerBoxImpl(
                    modifier = Modifier
                        .padding(
                            start = EinkSkeletonGroupTitleStart,
                            top = EinkSkeletonGroupTitleV,
                            bottom = EinkSkeletonGroupTitleV,
                        )
                        .width(EinkSkeletonGroupTitleWidth)
                        .height(EinkSkeletonGroupTitleHeight),
                )
                Column(modifier = Modifier.fillMaxWidth().surface(cardStyle, RectangleShape, hazeState = null)) {
                    repeat(rowsPerGroup) { rowIndex ->
                        if (rowIndex > 0) {
                            Box(modifier = Modifier.fillMaxWidth().height(EinkLineThickness).background(borderColor))
                        }
                        val titleFraction = EinkTitleWidthFractions[(groupIndex + rowIndex) % EinkTitleWidthFractions.size]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(EinkSkeletonGroupRowHeight)
                                .padding(horizontal = EinkSkeletonCardPadH),
                            horizontalArrangement = Arrangement.spacedBy(EinkSkeletonCardGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                DevEinkShimmerBoxImpl(
                                    modifier = Modifier.fillMaxWidth(titleFraction).height(EinkSkeletonTitleHeight),
                                )
                            }
                            Spacer(Modifier.width(MaterialTheme.mioSpacing.m))
                            DevEinkShimmerBoxImpl(
                                modifier = Modifier.width(EinkSkeletonGroupTrailingW).height(EinkSkeletonGroupTrailingH),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun DevEinkInsetCapsuleImpl(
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

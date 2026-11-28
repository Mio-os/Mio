package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.SchemeColorSlot
import com.mine.mio.core.designsystem.theme.style.solidStyle
import com.mine.mio.core.designsystem.theme.style.surface

// 骨架占位私有尺寸与节律参数（集中声明，见 design/claude/ui-rules.md §3.7）
private val SkeletonTitleHeight = 14.dp
private val SkeletonSubtitleHeight = 10.dp
private val SkeletonLineGap = 8.dp
private val SkeletonTrailingSize = 20.dp
private val SkeletonGroupTitleWidth = 76.dp
private val SkeletonGroupTitleHeight = 12.dp
private val SkeletonGroupRowHeight = 56.dp
private val SkeletonGroupRowTrailingWidth = 52.dp
private val SkeletonGroupRowTrailingHeight = 24.dp
private val SkeletonBarShape = RoundedCornerShape(6.dp)
private val TitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val SubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

// 自动化测试定位标签（供 Compose 逐帧防闪测试区分「骨架加载中」与「真为空」）
const val LOADABLE_SKELETON_TAG = "loadable_skeleton"

/**
 * 列表三态统一收口组件：
 * - loaded == false（首包尚未返回）→ 形态对齐骨架占位（绝不先闪「暂无」）；
 * - loaded == true && isEmpty → 标准空态 EmptyStateHint；
 * - loaded == true && !isEmpty → 正常列表内容。
 */
@Composable
fun LoadableListContent(
    loaded: Boolean,
    isEmpty: Boolean,
    emptyText: String,
    modifier: Modifier = Modifier,
    skeleton: @Composable () -> Unit = { EntityCardSkeletonList() },
    content: @Composable () -> Unit,
) {
    when {
        !loaded -> skeleton()
        isEmpty -> EmptyStateHint(text = emptyText, modifier = modifier.fillMaxSize())
        else -> content()
    }
}

/**
 * 与 EntityCard 同形同圆角同间距的微光骨架列表（Pinterest 式结构占位，消除云端/慢加载时的首帧「暂无」闪屏）。
 */
@Composable
fun EntityCardSkeletonList(
    modifier: Modifier = Modifier,
    count: Int = 4,
    grouped: Boolean = false,
    showSubtitle: Boolean = true,
    scrollable: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val spacing = if (grouped) Dimens.cardGroupItemSpacing else Dimens.spacingS
    val containerModifier = modifier
        .fillMaxWidth()
        .testTag(LOADABLE_SKELETON_TAG)
        .then(
            if (scrollable) {
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = LocalSettingsTabsTopInset.current, bottom = Dimens.segmentTabClearance)
            } else {
                Modifier
            },
        )
        .padding(contentPadding)

    Column(
        modifier = containerModifier,
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        repeat(count) { index ->
            val isFirst = index == 0
            val isLast = index == count - 1
            val shape = if (!grouped) {
                MaterialTheme.shapes.medium
            } else {
                RoundedCornerShape(
                    topStart = if (isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                    topEnd = if (isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                    bottomStart = if (isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                    bottomEnd = if (isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                )
            }
            val titleFraction = TitleWidthFractions[index % TitleWidthFractions.size]
            val subtitleFraction = SubtitleWidthFractions[index % SubtitleWidthFractions.size]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(solidStyle(SchemeColorSlot.SurfaceBright), shape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.entityCardPadding, vertical = Dimens.entityCardPaddingV),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ShimmerBox(
                        modifier = Modifier.size(Dimens.entityIconBase),
                        shape = CircleShape,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(SkeletonLineGap),
                    ) {
                        ShimmerBox(
                            modifier = Modifier
                                .fillMaxWidth(titleFraction)
                                .height(SkeletonTitleHeight),
                            shape = SkeletonBarShape,
                        )
                        if (showSubtitle) {
                            ShimmerBox(
                                modifier = Modifier
                                    .fillMaxWidth(subtitleFraction)
                                    .height(SkeletonSubtitleHeight),
                                shape = SkeletonBarShape,
                            )
                        }
                    }
                    ShimmerBox(
                        modifier = Modifier.size(SkeletonTrailingSize),
                        shape = CircleShape,
                    )
                }
            }
        }
    }
}

/**
 * 与 CardGroup 同构的设置/表单分组微光骨架（用于多路 combine 配置页与详情表单冷加载首帧占位）。
 */
@Composable
fun CardGroupSkeleton(
    modifier: Modifier = Modifier,
    groups: Int = 2,
    rowsPerGroup: Int = 3,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(LOADABLE_SKELETON_TAG),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
    ) {
        repeat(groups) { groupIndex ->
            Column(modifier = Modifier.fillMaxWidth()) {
                ShimmerBox(
                    modifier = Modifier
                        .padding(
                            start = Dimens.cardGroupTitleStart,
                            top = Dimens.cardGroupTitleVertical,
                            bottom = Dimens.cardGroupTitleVertical,
                        )
                        .width(SkeletonGroupTitleWidth)
                        .height(SkeletonGroupTitleHeight),
                    shape = SkeletonBarShape,
                )
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.cardGroupItemSpacing)) {
                    repeat(rowsPerGroup) { rowIndex ->
                        val isFirst = rowIndex == 0
                        val isLast = rowIndex == rowsPerGroup - 1
                        val shape = RoundedCornerShape(
                            topStart = if (isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                            topEnd = if (isFirst) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                            bottomStart = if (isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                            bottomEnd = if (isLast) Dimens.cardGroupCorner else Dimens.cardGroupInnerCorner,
                        )
                        val titleFraction = TitleWidthFractions[(groupIndex + rowIndex) % TitleWidthFractions.size]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(SkeletonGroupRowHeight)
                                .surface(solidStyle(SchemeColorSlot.SurfaceBright), shape)
                                .padding(horizontal = Dimens.entityCardPadding),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                ShimmerBox(
                                    modifier = Modifier
                                        .fillMaxWidth(titleFraction)
                                        .height(SkeletonTitleHeight),
                                    shape = SkeletonBarShape,
                                )
                            }
                            Spacer(Modifier.width(Dimens.spacingM))
                            ShimmerBox(
                                modifier = Modifier
                                    .width(SkeletonGroupRowTrailingWidth)
                                    .height(SkeletonGroupRowTrailingHeight),
                                shape = CircleShape,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun EntityCardSkeletonListPreview() {
    MioTheme {
        EntityCardSkeletonList(
            count = 3,
            contentPadding = PaddingValues(Dimens.pageSideInset),
        )
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun CardGroupSkeletonPreview() {
    MioTheme {
        CardGroupSkeleton(
            modifier = Modifier.padding(Dimens.pageSideInset),
        )
    }
}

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.mioShapes
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.surface
import kotlinx.coroutines.delay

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
private val SkeletonBarCorner = 6.dp
private val TitleWidthFractions = floatArrayOf(0.54f, 0.42f, 0.62f, 0.48f, 0.58f)
private val SubtitleWidthFractions = floatArrayOf(0.36f, 0.28f, 0.40f, 0.32f, 0.34f)

// 自动化测试定位标签（供 Compose 逐帧防闪测试区分「骨架加载中」与「真为空」）
const val LOADABLE_SKELETON_TAG = "loadable_skeleton"

// 快加载静默窗（ms）：本地磁盘 / Room 查询多在 5~30ms 内完成，静默窗内不亮骨架与转圈，杜绝快加载 1~2 帧闪烁；
// 超过该阈值（如云端节点/弱网）再显加载占位。
const val DEFAULT_LOADING_GRACE_MILLIS = 150L

private val DefaultLoadingSpinnerSize = 32.dp
private val DefaultLoadingSpinnerStroke = 3.dp

/**
 * 延迟加载门控（全仓唯一快加载防闪原语）：
 * - [loading] 为 false 时当帧立即归 false；
 * - [loading] 为 true 时静默等待 [delayMillis]，超时未完才返回 true。
 */
@Composable
fun rememberDelayedLoading(
    loading: Boolean,
    delayMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
): Boolean {
    var visible by remember { mutableStateOf(loading && delayMillis <= 0L) }
    LaunchedEffect(loading, delayMillis) {
        if (!loading) {
            visible = false
        } else if (delayMillis <= 0L) {
            visible = true
        } else {
            visible = false
            delay(delayMillis)
            visible = true
        }
    }
    return loading && visible
}

/**
 * 标准居中加载指示器（带 [LOADABLE_SKELETON_TAG] 供测试定位）。
 */
@Composable
fun CenteredLoadingIndicator(
    modifier: Modifier = Modifier,
    size: Dp = DefaultLoadingSpinnerSize,
    strokeWidth: Dp = DefaultLoadingSpinnerStroke,
) {
    Box(
        modifier = modifier.testTag(LOADABLE_SKELETON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        MioLoadingIndicator(
            size = size,
            strokeWidth = strokeWidth,
        )
    }
}

/**
 * 非列表型内容统一加载壳（SWR 保旧 + 静默窗防闪）：
 * - [loaded] == false：静默窗内保持空白占位（既不闪「暂无」也不闪 1 帧转圈/骨架），超过 [graceMillis] 再显 [placeholder]；
 * - [loaded] == true：即使后台刷新也持续渲染 [content]，绝不清空已有画面或闪回转圈。
 */
@Composable
fun LoadableContent(
    loaded: Boolean,
    modifier: Modifier = Modifier,
    graceMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
    placeholder: @Composable () -> Unit = { CenteredLoadingIndicator(Modifier.fillMaxSize()) },
    content: @Composable () -> Unit,
) {
    val showPlaceholder = rememberDelayedLoading(!loaded, graceMillis)
    if (!loaded) {
        if (showPlaceholder) placeholder() else Box(modifier)
    } else {
        content()
    }
}

/**
 * 列表三态统一收口组件（SWR 保旧 + 静默窗防闪）：
 * - loaded == false（首包尚未返回）→ 静默窗内空白占位，超过 [graceMillis] 显形态对齐骨架（绝不先闪「暂无」也不闪 1 帧骨架）；
 * - loaded == true && isEmpty → 标准空态 EmptyStateHint；
 * - loaded == true && !isEmpty → 正常列表内容。
 */
@Composable
fun LoadableListContent(
    loaded: Boolean,
    isEmpty: Boolean,
    emptyText: String,
    modifier: Modifier = Modifier,
    graceMillis: Long = DEFAULT_LOADING_GRACE_MILLIS,
    skeleton: @Composable () -> Unit = { EntityCardSkeletonList() },
    emptyContent: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val showSkeleton = rememberDelayedLoading(!loaded, graceMillis)
    when {
        !loaded -> if (showSkeleton) skeleton() else Box(modifier)
        isEmpty -> emptyContent?.invoke() ?: EmptyStateHint(text = emptyText, modifier = modifier.fillMaxSize())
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
    val spacing = if (grouped) MaterialTheme.mioShapes.groupItemSpacing else Dimens.spacingS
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
        val barShape = MaterialTheme.mioShapes.shapeFor(SkeletonBarCorner)
        val kit = LocalMioStyleKit.current
        val shapes = kit.shapes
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
            val titleFraction = TitleWidthFractions[index % TitleWidthFractions.size]
            val subtitleFraction = SubtitleWidthFractions[index % SubtitleWidthFractions.size]
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape),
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
                        shape = avatarShape,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(SkeletonLineGap),
                    ) {
                        ShimmerBox(
                            modifier = Modifier
                                .fillMaxWidth(titleFraction)
                                .height(SkeletonTitleHeight),
                            shape = barShape,
                        )
                        if (showSubtitle) {
                            ShimmerBox(
                                modifier = Modifier
                                    .fillMaxWidth(subtitleFraction)
                                    .height(SkeletonSubtitleHeight),
                                shape = barShape,
                            )
                        }
                    }
                    ShimmerBox(
                        modifier = Modifier.size(SkeletonTrailingSize),
                        shape = pillShape,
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
        val barShape = MaterialTheme.mioShapes.shapeFor(SkeletonBarCorner)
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
                    shape = barShape,
                )
                Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioShapes.groupItemSpacing)) {
                    repeat(rowsPerGroup) { rowIndex ->
                        val shapes = MaterialTheme.mioShapes
                        val isFirst = rowIndex == 0
                        val isLast = rowIndex == rowsPerGroup - 1
                        val shape = shapes.shapeFor(
                            topStart = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            topEnd = if (isFirst) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            bottomEnd = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                            bottomStart = if (isLast) shapes.groupOuterCorner else shapes.groupInnerCorner,
                        )
                        val titleFraction = TitleWidthFractions[(groupIndex + rowIndex) % TitleWidthFractions.size]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(SkeletonGroupRowHeight)
                                .surface(LocalSurfaceEngine.current.surface(SurfaceSlot.Card, null), shape)
                                .padding(horizontal = Dimens.entityCardPadding),
                            horizontalArrangement = Arrangement.spacedBy(Dimens.entityCardContentGap),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                ShimmerBox(
                                    modifier = Modifier
                                        .fillMaxWidth(titleFraction)
                                        .height(SkeletonTitleHeight),
                                    shape = barShape,
                                )
                            }
                            Spacer(Modifier.width(Dimens.spacingM))
                            ShimmerBox(
                                modifier = Modifier
                                    .width(SkeletonGroupRowTrailingWidth)
                                    .height(SkeletonGroupRowTrailingHeight),
                                shape = LocalMioStyleKit.current.tokens.shapes.pill,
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

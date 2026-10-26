package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.R
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens

// 详情页私有尺寸（集中声明，ui-rules §3.7）
private val DetailHeaderMinHeight = 56.dp
private val DetailHeaderIconSize = 24.dp
private val DetailHeaderActionPadding = 12.dp

/** 弹窗详情页高度区间（2026-10-26 用户令）：**最低 40%、最高 80%** 可用高。
 *  内容矮 ⇒ 撑到下限（不再细成一条）；内容高 ⇒ 到上限后列内滚动。 */
private const val DetailMinHeightFraction = 0.4f
private const val DetailMaxHeightFraction = 0.8f

/**
 * **弹窗内详情页公共壳**（2026-10-26 上提 designsystem）：返回头 + 单滚动内容列 + 可选页脚槽。
 *
 * 高度 = **内容自适应 + 区间夹紧**：外层 `heightIn(min = 可用高 × 0.4, max = 可用高 × 0.8)`，
 * 滚动列 `weight(1f, fill = false)` ⇒ 短内容（参数页 / 子代理空态）落在下限、长内容（工具 / 记忆）到上限内滚，
 * 切页 / 换页签高度变化不硬跳（ui-rules §3.9）。
 *
 * 消费方：`feature:chat` 配置弹窗各详情页、`feature:memory` 会话记忆 sheet 页（两次法则上提）。
 */
@Composable
fun SheetDetailPage(
    title: String,
    onBack: () -> Unit,
    /** 页脚固定槽（多页签详情页挂底部药丸页签条；滚动只滚内容、页脚常驻）。 */
    bottomBar: (@Composable () -> Unit)? = null,
    /** 返回头右侧动作（如「新建」图标）。 */
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val minHeight = maxHeight * DetailMinHeightFraction
        val capped = maxHeight * DetailMaxHeightFraction
        // 页高 = 头部 + 内容自然高（页脚叠底不占位），夹在 [40%, 80%]——
        // 内容矮 ⇒ 停在 40% 且内容**上下居中**；内容高 ⇒ 停在 80% 并列内滚动（2026-10-26 用户令）
        var headerPx by remember { mutableIntStateOf(0) }
        var contentPx by remember { mutableIntStateOf(0) }
        val clearance = if (bottomBar != null) Dimens.segmentTabClearance else Dimens.spacingL
        val density = LocalDensity.current
        val targetHeight = with(density) {
            val natural = (headerPx + contentPx).toDp() + clearance
            natural.coerceIn(minHeight, capped)
        }
        val animatedHeight by animateDpAsState(targetHeight, label = "sheetDetailHeight")
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedHeight),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SheetDetailHeader(
                    title = title,
                    onBack = onBack,
                    actions = actions,
                    modifier = Modifier.onSizeChanged { headerPx = it.height },
                )
                // 内容区 = 剩余高度；内容矮时上下居中（空态就在正中），高时滚动
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Dimens.pageSideInset)
                        .padding(bottom = clearance)
                        .onSizeChanged { contentPx = it.height },
                    verticalArrangement = Arrangement.spacedBy(
                        Dimens.spacingL,
                        Alignment.CenterVertically,
                    ),
                    content = content,
                )
            }
            if (bottomBar != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = Dimens.pageSideInset)
                        .padding(bottom = Dimens.segmentTabBottomMargin),
                ) {
                    bottomBar()
                }
            }
        }
    }
}
/** 详情页返回头：左返回箭头 + 标题 + 右侧动作（无返回箭头 = 用户不知道能滑回去，故恒有）。 */
@Composable
private fun SheetDetailHeader(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = DetailHeaderMinHeight)
            .padding(horizontal = Dimens.spacingXs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = AppIcons.Back,
                contentDescription = stringResource(R.string.settings_back),
                modifier = Modifier.size(DetailHeaderIconSize),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier
                .weight(1f)
                .padding(start = Dimens.spacingXs),
        )
        actions()
    }
}



/**
 * 详情页分区：小标题（primary titleSmall，右可带动作）+ surfaceBright 圆角卡。
 * 与助手思考子页四分区同构，但本件自持于 designsystem（chat 弹窗各详情页 + 记忆 sheet 页共用）。
 */
@Composable
fun SheetDetailSection(
    title: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Dimens.cardGroupTitleStart),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null) {
                TextButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = DetailHeaderActionPadding, vertical = 0.dp),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(Dimens.cardGroupCorner),
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            Column(
                modifier = Modifier.padding(Dimens.spacingM),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                content = content,
            )
        }
    }
}
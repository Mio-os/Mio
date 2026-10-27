package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens

// 详情页私有尺寸（集中声明，ui-rules §3.7）
private val DetailHeaderMinHeight = 56.dp
private val DetailHeaderIconSize = 24.dp
private val DetailHeaderActionPadding = 12.dp

/** 详情页高度下限 / 上限（占可用高）。**页高随内容自适应**，夹在这两条之间（2026-10-26 用户令）。 */
private const val DetailMinHeightFraction = 0.4f
private const val DetailMaxHeightFraction = 0.8f

/**
 * **弹窗内详情页公共壳**（2026-10-26 上提 designsystem）：返回头 + 单滚动内容列 + 可选叠底页脚。
 *
 * **页高纪律（两条并列，缺一即错，别只修一半）**：
 *  1. **按内容自适应**：页高 = 头部 + 内容自然高 + 页脚避让，**夹在 [可用高 × 40%, 可用高 × 80%]**
 *     ——短内容（参数页 / 空记忆）落 40%，长内容（工具 / 记忆列表）到 80% 后列内滚动。
 *     内容自然高由**滚动容器内部的包裹列** `onSizeChanged` 取得（滚动容器给子级无界高 ⇒ 量到的是内容高，
 *     不是视口高；量视口 = 自指循环，页高会在 40/80 之间反复跳）。
 *  2. **手势期间视口冻结**：外层正在被拖动 / 键盘在场时**不再更新页高**（锁定当帧值），收手后再动画收口。
 *     多行输入框的框内滚动依赖手势期间恒定的视口——视口若跟着高度动画变化，内层到边界与外层 `maxValue`
 *     互推，表现就是「框里拖不动 / 页面抢手指」。
 *
 * 页脚**叠底**（`align(BottomCenter)`，不参与高度计算），内容列底部留 `segmentTabClearance` 避让。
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
    /** 内容是否由页面壳提供外层滚动（默认 true）。内容自带滚动容器时传 false（禁同轴双滚）。 */
    contentScrollable: Boolean = true,
    /** 内容自带滚动（contentScrollable=false）时**无法量内容高**，用本参数显式给页高比例
     *  （null = 上限 80%）。能走 contentScrollable=true 的页面别用它——那才是按内容自适应的正统路径。 */
    fixedHeightFraction: Float? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val minHeight = maxHeight * DetailMinHeightFraction
        val maxHeightCap = maxHeight * DetailMaxHeightFraction
        val clearance = if (bottomBar != null) Dimens.segmentTabClearance else Dimens.spacingL
        val density = LocalDensity.current

        var headerPx by remember { mutableIntStateOf(0) }
        var contentPx by remember { mutableIntStateOf(0) }
        val scrollState = rememberScrollState()
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        // 手势 / 键盘在场 ⇒ 冻结页高（多行框框内滚动需要手势期间恒定的视口）
        val freeze = !contentScrollable || scrollState.isScrollInProgress || imeVisible

        val headerDp = with(density) { headerPx.toDp() }
        val contentDp = with(density) { contentPx.toDp() }
        val natural = headerDp + contentDp + clearance
        val target = natural.coerceIn(minHeight, maxHeightCap)
        val animated by animateDpAsState(target, label = "sheetDetailHeight")

        var frozen by remember { mutableStateOf<Dp?>(null) }
        LaunchedEffect(freeze) { frozen = if (freeze) animated else null }
        // 内容自带滚动的页面无法「量内容」（容器 fillMaxSize）⇒ 由调用方显式给比例，避免自指循环
        val pageHeight = when {
            !contentScrollable -> maxHeight * (fixedHeightFraction ?: DetailMaxHeightFraction)
            else -> frozen ?: animated
        }
        // 内容区的**最小高** = 页高 − 头部 − 页脚避让：短内容靠它在内容区**上下居中**（空态居中），
        // 长内容自然超过它 ⇒ 该下限失效、列内滚动
        val innerMinHeight = (pageHeight - headerDp - clearance).coerceAtLeast(0.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(pageHeight),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SheetDetailHeader(
                    title = title,
                    onBack = onBack,
                    actions = actions,
                    modifier = Modifier.onSizeChanged { headerPx = it.height },
                )
                val baseModifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = Dimens.pageSideInset)
                    .padding(bottom = clearance)
                if (contentScrollable) {
                    Column(modifier = baseModifier.verticalScroll(scrollState)) {
                        // 两层分工（量高与居中必须分开，否则 min 下限会被量进"内容高"⇒ 页高只增不减）：
                        //  Box 吃 min 下限负责**居中**；内层 Column 才是被测量的**内容自然高**
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = innerMinHeight),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onSizeChanged { contentPx = it.height },
                                verticalArrangement = Arrangement.spacedBy(
                                    Dimens.spacingL,
                                    Alignment.CenterVertically,
                                ),
                                content = content,
                            )
                        }
                    }
                } else {
                    // 页面自身不滚：内容自己持滚动（记忆页 MemoryTabBody 自带 verticalScroll + LazyColumn，
                    // 再套外层滚动会「同轴双滚 + LazyColumn 在无界高里测量」直接炸）。
                    // 高 = 内容高，夹 [40%, 80%]；由容器上的 onSizeChanged 计量（内容自带滚动的页面
                    // 在空态时会自己 weight(1f) 铺满，量到的就是它要的高度）
                    Column(
                        modifier = baseModifier,
                        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                        content = content,
                    )
                }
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

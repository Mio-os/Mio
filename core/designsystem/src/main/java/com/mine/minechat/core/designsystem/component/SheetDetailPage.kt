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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.R
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.log.ProbeGate

// 详情页私有尺寸（集中声明，ui-rules §3.7）
private val DetailHeaderMinHeight = 56.dp
private val DetailHeaderIconSize = 24.dp
private val DetailHeaderActionPadding = 12.dp

/** 页高比例区间：[40%, 80%] 可用高（2026-10-26 用户令）。 */
private const val DetailMinHeightFraction = 0.4f
private const val DetailMaxHeightFraction = 0.8f

/**
 * **弹窗内详情页公共壳**（2026-10-26 上提 designsystem）：标头 + 内容区 + 可选叠底页脚。
 *
 * ## 页高 = **连续钳制**（2026-10-27 用户令重申三则）
 * 页高 = 标头高 + **内容自然高** + 页脚避让，再**夹到** `[可用高 × 40%, 可用高 × 80%]`：
 *  - 自然高低于 40% ⇒ 页高 = 40%（短内容页落此下限，壳在内容区把内容双轴居中）；
 *  - 自然高高于 80% ⇒ 页高 = 80%（封顶，内容在内部滚动）；
 *  - 区间内 ⇒ 页高贴内容**连续**变化（少一行矮一点、多一行高一点）。
 * 40/80 是钳子的两个**夹面**，不是两个**档位**：页高路径上禁止任何按空/非空分档的 `if`，
 * 也禁止 fill/weight 撑满被测节点（量到"分配高" = 档位化的另一条路，两条都会退化成
 * "不是 40% 就是 80%"——2026-10-27 事故）。
 *
 * ## 内容有两种承载方式（共用同一套「占位/量高分家」纪律）
 *  - [contentScrollable] = true（默认）：壳提供外层 `verticalScroll`（子级无界高 ⇒ 量到自然高）；
 *    `Box(heightIn(min = 内容区高), Center)` 负责短内容居中，内层 wrap-content 列才是被测节点。
 *  - [contentScrollable] = false：内容自带滚动（LazyColumn 列表）——壳给
 *    `Box(heightIn(min = 内容区高, max = 80% 内容区高), Center)` 的**有界**容器
 *    （LazyColumn 无界高里会炸），内层 wrap-content 列同样是被测节点：少则矮、多则高、
 *    超上限后由列表自己滚。
 *  - **量高与占位分家**：一切"吃分配高"的节点（Box 的 min / weight / fill）不得同时是被测节点，
 *    否则视口←页高←实测←视口自指，页高在 40/80 间跳档。
 *
 * 手势 / 键盘在场时冻结页高（视口必须恒定，否则多行输入框的框内滚动会与页面互抢）。
 */
@Composable
fun SheetDetailPage(
    title: String,
    onBack: () -> Unit,
    /** 页脚固定槽（多页签详情页挂底部药丸页签条；滚动只滚内容、页脚常驻）。 */
    bottomBar: (@Composable () -> Unit)? = null,
    /** 返回头右侧动作（如「新建」图标）。 */
    actions: @Composable RowScope.() -> Unit = {},
    /** 内容是否由页面壳提供外层滚动（默认 true）。内容自带滚动容器（LazyColumn 列表）时传 false。 */
    contentScrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val minHeight = maxHeight * DetailMinHeightFraction
        val maxHeightCap = maxHeight * DetailMaxHeightFraction
        // 页脚避让 = 药丸高（36 + 2×4）+ 底边距 28dp = 页脚真实占位
        val footerClearance = Dimens.segmentTabHeight + Dimens.segmentTabInnerPadding * 2 + Dimens.segmentTabBottomMargin
        val clearance = if (bottomBar != null) footerClearance else Dimens.spacingL
        val density = LocalDensity.current

        var headerPx by remember { mutableIntStateOf(0) }
        var contentPx by remember { mutableIntStateOf(0) }
        val scrollState = rememberScrollState()
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        // 手势 / 键盘在场 ⇒ 冻结页高（多行框框内滚动需要整段手势里恒定的视口）
        val freeze = scrollState.isScrollInProgress || imeVisible

        val headerDp = with(density) { headerPx.toDp() }
        val contentDp = with(density) { contentPx.toDp() }
        // 页高 = 标头 + 实测内容自然高 + 页脚避让，**无条件**夹 [40%, 80%]（2026-10-27 用户令重申三则：
        // 低于 40% ⇒ 40%、高于 80% ⇒ 80%、区间内贴内容连续升高）。下限不许按空/非空分档——
        // 「短内容页与空态同落 40%」本就是钳制语义，不是 bug，改成分档 = 退化成两端跳。
        val target = (headerDp + contentDp + clearance).coerceIn(minHeight, maxHeightCap)
        val animated by animateDpAsState(target, label = "sheetDetailHeight")

        var frozen by remember { mutableStateOf<Dp?>(null) }
        LaunchedEffect(freeze) { frozen = if (freeze) animated else null }
        val pageHeight = frozen ?: animated
        // 取证探针（随全局 ProbeGate，默认关）：量高链路全数字——40/80 钳制诊断专用（2026-10-27 临时开）
        if (ProbeGate.ON) android.util.Log.d(
            "SheetDetailProbe",
            "avail=${maxHeight.value.toInt()}dp screen=${LocalConfiguration.current.screenHeightDp}dp " +
                "floor=${minHeight.value.toInt()}dp cap=${maxHeightCap.value.toInt()}dp " +
                "header=${headerPx}px content=${contentPx}px clearance=${clearance.value.toInt()}dp " +
                "target=${target.value.toInt()}dp page=${pageHeight.value.toInt()}dp " +
                "frozen=${frozen != null} scrollable=$contentScrollable",
        )
        // 内容区可用高（页高 − 标头 − 页脚避让）：短内容靠它上下居中；自带滚动的内容靠它当滚动上限
        val innerHeight = (pageHeight - headerDp - clearance).coerceAtLeast(0.dp)
        val innerMaxAtCap = (maxHeightCap - headerDp - clearance).coerceAtLeast(0.dp)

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
                        // Box 吃 min 下限负责居中；内层 Column 才是被测量的内容自然高（分工不能合并）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = innerHeight),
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
                    // 内容自带滚动：**不能用 weight**（weight = 分配高 ⇒ 量到的是分配值，页高永远不动 = 自指）。
                    // 与 contentScrollable = true 同一套「占位/量高分家」：外层 Box 吃
                    // [内容区高, 80% 内容区高] 负责短内容居中 / 长内容封顶（有界 ⇒ LazyColumn 不炸），
                    // 内层 wrap-content 列才是被测节点（少则矮、多则高、超上限由列表自己滚）。
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = Dimens.pageSideInset)
                            .padding(bottom = clearance)
                            .heightIn(min = innerHeight, max = innerMaxAtCap),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { contentPx = it.height },
                            verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
                            content = content,
                        )
                    }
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

/** 详情页标头：左返回箭头 + 标题 + 右侧动作（无返回箭头 = 用户不知道能滑回去，故恒有）。 */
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

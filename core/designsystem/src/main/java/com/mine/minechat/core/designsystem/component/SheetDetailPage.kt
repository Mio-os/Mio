package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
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

/** 整高封顶比例：80% 整个弹窗可见高。**40% 下限已撤**（2026-10-27 用户令：下限 322dp 高于单行 48~80dp，
 *  0–2 条内容全被抹平看不出动态 ⇒ 拍板「删 40%，保动态撑高」——见 KDoc）。 */
private const val DetailMaxHeightFraction = 0.8f

/**
 * M3 ModalBottomSheet 拖把手柄的占位高（2026-10-27 XML 实测 144px @ density 3.0 = 48dp）。
 * 把手在页外由弹窗壳持有、不归本件布局，但**计入 40/80 的整高账**（用户令：内容 + 底部 + 顶部 + 拖把 = 整高）。
 */
private val SheetHandleFootprint = 48.dp

/**
 * **弹窗内详情页公共壳**（2026-10-26 上提 designsystem）：标头 + 内容区 + 可选叠底页脚。
 *
 * ## 计量单位 = **整个弹窗可见高**；**无下限、只封顶**（均 2026-10-27 用户令定稿）
 * 整高 = 拖把手柄 + 标题栏 + 内容滚动区 + 底部导航栏占位：
 *  - 整高自然值高于 80% ⇒ 整高 = 80%（封顶，内容在内部滚动）；
 *  - 其余 ⇒ 整高贴内容**连续**变化——每加一行长一行高，空态 = 纯结构件高（页小，正常）；
 *  - 内容滚动区严格在**标题栏下缘 ⇆ 底部导航栏上缘**之间——底部栏是悬浮件，
 *    其占位带（[clearance]）底下看不到内容，**不是内容滚动区**，只作真实占位进整高账；
 *  - 把手在页外 ⇒ 页高 = 整高 − [SheetHandleFootprint]。
 *  - **40% 下限撤除缘由**：下限（322dp）高于单行内容（48~80dp），0–2 条全被抹平 = 看不出动态；
 *    用户拍板「删 40%，保动态撑高」。空态/短内容页因此明显变矮——这是拍板的代价，不是 bug，
 *    不得据此回加下限或按空/非空分档（分档 = 档位化回归，见 2026-10-27 事故）。
 * 80 是夹面不是档位：整高路径上禁止任何按空/非空分档的 `if`，
 * 也禁止 fill/weight 撑满被测节点（量到"分配高" = 档位化的另一条路，两条都会退化成
 * "不是焊死就是顶死"——2026-10-27 事故）。
 *
 * ## 内容有两种承载方式（共用同一套「占位/量高分家」纪律）
 *  - [contentScrollable] = true（默认）：壳提供外层 `verticalScroll`（子级无界高 ⇒ 量到自然高）；
 *    `Box(heightIn(min = 内容区高), Center)` 负责短内容居中，内层 wrap-content 列才是被测节点。
 *  - [contentScrollable] = false：内容自带滚动（LazyColumn 列表）——壳给
 *    `Box(heightIn(min = 内容区高, max = 封顶内容区高), Center)` 的**有界**容器
 *    （LazyColumn 无界高里会炸），内层 wrap-content 列同样是被测节点：少则矮、多则高、
 *    超上限后由列表自己滚。
 *  - **量高与占位分家**：一切"吃分配高"的节点（Box 的 min / weight / fill）不得同时是被测节点，
 *    否则视口←页高←实测←视口自指，页高在 40/80 间跳档。
 *  - **页高不反哺量高**（2026-10-27 撤下限后立）：内层量高列 wrapContentHeight(unbounded) 无界量高，
 *    页高动画值不得成为任何测量节点的上限——否则「页高←实测←页高」自指环会把最弱节点压坍
 *    （实测：标头量成 0 骑到内容上 / 空态内容压成 0 提示消失）。页高只管放置与裁切（页 Box clipToBounds），
 *    滚动视口用显式高度跟页高（只定视口、不参与量高）。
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
        // 计量单位 = 整个弹窗可见高 = 把手占位 + 页高（页高 = 标题栏 + 内容滚动区 + 底部导航栏占位）。
        // 40/80 钳「整高」（2026-10-27 用户令：内容 + 底部 + 顶部 + 拖把，整个高度是 40~80），
        // 把手在页外 ⇒ 页高 = 钳后整高 − 把手占位。
        val sheetAvail = maxHeight + SheetHandleFootprint
        val wholeCap = sheetAvail * DetailMaxHeightFraction
        // 页脚避让 = 药丸高（36 + 2×4）+ 底边距 28dp = 底部导航栏真实占位（悬浮带，不是内容滚动区）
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
        // 整高 = 把手 + 标头 + 实测内容自然高 + 底部导航栏占位，**只封顶 80%**、无下限
        // （2026-10-27 用户令撤除 40% 下限保「每条内容可见长高」：原下限 322dp 高于单行 48~80dp，
        // 0–2 条全被抹平。空态/短内容页明显变矮是拍板代价，不是 bug）。
        val whole = (SheetHandleFootprint + headerDp + contentDp + clearance).coerceAtMost(wholeCap)
        val target = whole - SheetHandleFootprint
        val animated by animateDpAsState(target, label = "sheetDetailHeight")

        var frozen by remember { mutableStateOf<Dp?>(null) }
        LaunchedEffect(freeze) { frozen = if (freeze) animated else null }
        val pageHeight = frozen ?: animated
        // 取证探针（随全局 ProbeGate，默认关）：整高链路全数字——封顶/动态撑高诊断专用（2026-10-27 挂）
        if (ProbeGate.ON) android.util.Log.d(
            "SheetDetailProbe",
            "sheet=${sheetAvail.value.toInt()}dp avail=${maxHeight.value.toInt()}dp " +
                "screen=${LocalConfiguration.current.screenHeightDp}dp " +
                "cap=${wholeCap.value.toInt()}dp " +
                "handle=${SheetHandleFootprint.value.toInt()}dp header=${headerPx}px content=${contentPx}px " +
                "clearance=${clearance.value.toInt()}dp whole=${whole.value.toInt()}dp " +
                "page=${pageHeight.value.toInt()}dp frozen=${frozen != null} scrollable=$contentScrollable",
        )
        // 内容区可用高（页高 − 标头 − 底部导航栏占位）：短内容靠它上下居中；自带滚动的内容靠它当滚动上限
        val innerHeight = (pageHeight - headerDp - clearance).coerceAtLeast(0.dp)
        val innerMaxAtCap = (wholeCap - SheetHandleFootprint - headerDp - clearance).coerceAtLeast(0.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(pageHeight)
                // 无界量高后内层可能瞬态超出页高（动画追赶中），收进页内不越界画到页脚带上
                .clipToBounds(),
        ) {
            // **量高不反哺页高**（2026-10-27 撤下限后立规）：本列 wrapContentHeight(unbounded) 无界量高——
            // 页高动画值绝不能成为标头/内容的测量上限，否则「页高←实测←页高」自指环会把最弱节点
            // 压坍（实测：标头被压成 0 骑到内容上 / 空态内容被压成 0 提示消失）。
            // 页高只管放置与裁切；滚动视口用显式高度跟页高（只定视口、不参与量高）。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(Alignment.Top, unbounded = true),
            ) {
                SheetDetailHeader(
                    title = title,
                    onBack = onBack,
                    actions = actions,
                    modifier = Modifier.onSizeChanged { headerPx = it.height },
                )
                // 视口显式跟页高（原 weight(1f) 在无界量高列里不成立）；insets 与避让在视口内
                val baseModifier = Modifier
                    .height((pageHeight - headerDp).coerceAtLeast(0.dp))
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

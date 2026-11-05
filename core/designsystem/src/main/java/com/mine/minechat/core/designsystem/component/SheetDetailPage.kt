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

// 整高封顶比例：80% 整个弹窗可见高；无下限、保动态撑高（空态/短内容页明显变矮是拍板代价）
private const val DetailMaxHeightFraction = 0.8f

// M3 ModalBottomSheet 拖把手柄的占位高（页外持有，但计入整高账）
private val SheetHandleFootprint = 48.dp

// 弹窗内详情页公共壳：标头 + 内容区 + 可选叠底页脚；计量单位 = 整个弹窗可见高，
// 只封顶 80%、无下限、整高随内容连续变化；自滚容器禁入内容区，手势/键盘在场时冻结页高
@Composable
fun SheetDetailPage(
    title: String,
    onBack: () -> Unit,
    // 页脚固定槽（底部药丸页签条；滚动只滚内容、页脚常驻）
    bottomBar: (@Composable () -> Unit)? = null,
    // 返回头右侧动作（如「新建」图标）
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // 整高 = 把手占位 + 页高；只封顶 80%、无下限
        val sheetAvail = maxHeight + SheetHandleFootprint
        val wholeCap = sheetAvail * DetailMaxHeightFraction
        // 页脚避让 = 药丸高 + 底边距（悬浮占位带，不是内容滚动区）
        val footerClearance = Dimens.segmentTabHeight + Dimens.segmentTabInnerPadding * 2 + Dimens.segmentTabBottomMargin
        val clearance = if (bottomBar != null) footerClearance else Dimens.spacingL
        val density = LocalDensity.current

        var headerPx by remember { mutableIntStateOf(0) }
        var contentPx by remember { mutableIntStateOf(0) }
        val scrollState = rememberScrollState()
        val imeVisible = WindowInsets.ime.getBottom(density) > 0
        // 手势 / 键盘在场 ⇒ 冻结页高（视口恒定）
        val freeze = scrollState.isScrollInProgress || imeVisible

        val headerDp = with(density) { headerPx.toDp() }
        val contentDp = with(density) { contentPx.toDp() }
        // 整高 = 把手 + 标头 + 实测内容自然高 + 底部导航栏占位，只封顶 80%、无下限
        val whole = (SheetHandleFootprint + headerDp + contentDp + clearance).coerceAtMost(wholeCap)
        val target = whole - SheetHandleFootprint
        val animated by animateDpAsState(target, label = "sheetDetailHeight")

        var frozen by remember { mutableStateOf<Dp?>(null) }
        LaunchedEffect(freeze) { frozen = if (freeze) animated else null }
        val pageHeight = frozen ?: animated
        // 取证探针（随全局 ProbeGate，默认关）：整高链路诊断专用
        if (ProbeGate.ON) android.util.Log.d(
            "SheetDetailProbe",
            "sheet=${sheetAvail.value.toInt()}dp avail=${maxHeight.value.toInt()}dp " +
                "screen=${LocalConfiguration.current.screenHeightDp}dp " +
                "cap=${wholeCap.value.toInt()}dp " +
                "handle=${SheetHandleFootprint.value.toInt()}dp header=${headerPx}px content=${contentPx}px " +
                "clearance=${clearance.value.toInt()}dp whole=${whole.value.toInt()}dp " +
                "page=${pageHeight.value.toInt()}dp frozen=${frozen != null}",
        )
        // 内容区可用高（页高 − 标头 − 底部导航栏占位）：短内容靠它上下居中
        val innerHeight = (pageHeight - headerDp - clearance).coerceAtLeast(0.dp)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(pageHeight)
                // 无界量高后内层可能瞬态超出页高（动画追赶中），收进页内
                .clipToBounds(),
        ) {
            // 量高不反哺页高：本列无界量高，页高动画值不得成为测量上限（防自指环压坍最弱节点）；
            // 页高只管放置与裁切，滚动视口用显式高度跟页高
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
                // 视口显式跟页高；insets 与避让在视口内
                val baseModifier = Modifier
                    .height((pageHeight - headerDp).coerceAtLeast(0.dp))
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = Dimens.pageSideInset)
                    .padding(bottom = clearance)
                Column(modifier = baseModifier.verticalScroll(scrollState)) {
                    // Box 吃 min 下限负责居中；内层 Column 才是被测的内容自然高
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

// 详情页标头：左返回箭头 + 标题 + 右侧动作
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

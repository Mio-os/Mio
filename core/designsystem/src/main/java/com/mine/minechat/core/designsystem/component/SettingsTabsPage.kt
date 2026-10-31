package com.mine.minechat.core.designsystem.component

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * 页签式设置/编辑页统一骨架：折叠顶栏 + **悬浮底部页签条** + 页签内滚内容区。
 * 与 [SettingsPage]（整页单滚动）同族互补：需要「页签固定，各页签独立滚动」时用本骨架。
 *
 * ## 一个位置，两种写入（2026-10-31 统一定稿）
 *
 * **页签形态 = 一律翻页器**（`HorizontalPager`）：不再有「这页开、那页不开」的开关。
 * 位置唯一 = `pagerState` 的 `currentPage + currentPageOffsetFraction`——
 * 内容按它排布，底部药丸也读它；点击药丸 = 给同一位置下达移动任务（`animateScrollToPage`），
 * 横拖内容或横拖药丸本体（骨架把 `Modifier.scrollable(pagerState)` 交给药丸）= 直接写位置。
 * 药丸的**拉伸形变**（elastic：领先边 ease-out、后随边 ease-in，中途拉长约 41% 格距、到站收回整格）
 * 由同一个位置推导（[SegmentTabMath] + [segmentWindowStartContinuous]），三种输入同一种身体感。
 * 统一性由**结构**保证：参数里没有开关，任何页签页都不可能漏接。
 *
 * **手势红线改运行时规则（2026-10-31）**：曾经靠「页级开关」避开多行输入框——
 * Pager 的横向仲裁会抢框内竖滚（2026-10-25 McpServerDetail 实测定案）。现在改成**键盘在场时
 * 骨架自动关闭横拖**（`userScrollEnabled = !keyboardVisible`，药丸拖动同一闸）：编辑态下横滑让位
 * 给输入框，收键盘即恢复。判据是运行时 IME inset，**不是页面身份**——所以没有分叉，
 * 也不再需要「哪一页能滑」的台账。点药丸切页不受此闸影响（编辑中仍可点着换页）。
 *
 * ## 悬浮覆盖型（2026-10-07 批次）
 *
 * content 全高（fillMaxSize），[SegmentTabRow] 药丸浮于内容之上（左右 `pageSideInset` 边距内
 * `fillMaxWidth` 动态撑开、BottomCenter overlay + 投影），**内容从条底下穿过**
 * （列表滚动时从条背后经过——世界书悬浮「添加条目」按钮同款语义）。
 * **宿主滚动容器底部避让规约：content 里各 tab 的列表/表单滚动容器 bottom =
 * `Dimens.segmentTabClearance`**（最后内容静止时露在条上方；世界书详情悬浮「添加条目」按钮仍用
 * `fabClearance`，两 token 分工）。[tabs] 传 null = 单页形态（无页签条、无翻页器，逐字保旧）。
 *
 * **两侧动作圆（2026-10-22 提供商页）**：[bottomBarLeading] / [bottomBarTrailing] 非空时，
 * 底部条从「药丸撑满」变 `[圆 · 药丸(weight) · 圆]` 一行；两者全 null 时行为与旧版一致。
 * 键盘沉降对本行同样生效（整条一起隐藏）。
 *
 * **键盘不变量（硬约束）**：骨架在 padding(innerPadding) 之后统一消费 IME inset
 * （imePadding）——键盘弹出时内容视口真实压缩，[CursorFollowTextField] 的外层 bringIntoView
 * 顶起协议以此为物理前提。页面禁止自行处理键盘 inset、禁止绕开公共骨架手搭 Scaffold
 * （历史缺陷：四页手搭骨架全部漏掉 imePadding，Scaffold 的 innerPadding 又不含 IME）。
 *
 * 「页签 → 内容」分发由调用方在 [content] 内给出（tabBody weight(1f) 占满剩余高度）；
 * [horizontalPadding] = true 时**只给内容列**加 `pageSideInset`（底栏不参与——它自己只吃一份，
 * 否则两层叠加会把药丸挤窄，2026-10-22 修复）。悬浮条自身 wrap 居中（navigationBarsPadding
 * 手势条避让由骨架统一给）。
 *
 * 提示条（2026-10-26 全局单宿主化）：骨架**不再有 `snackbarHost` 槽**——提示条由 app 根层
 * `AppSnackbarRoot` 统一挂在导航容器之外（唯一宿主、顶部、系统 inset 自适应），页签页只需
 * `rememberAppSnackbarState().show(...)` 发消息，不因此手搭 Scaffold。
 */
@Composable
fun SettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    tabs: List<String>? = null,
    selectedTab: Int = 0,
    onTabSelect: (Int) -> Unit = {},
    horizontalPadding: Boolean = false,
    topBarActions: @Composable RowScope.() -> Unit = {},
    /** 底部条左侧动作圆（null = 无；非空时药丸收窄、与圆并排）。 */
    bottomBarLeading: (@Composable () -> Unit)? = null,
    /** 底部条右侧动作圆（null = 无；非空时药丸收窄、与圆并排）。 */
    bottomBarTrailing: (@Composable () -> Unit)? = null,
    /**
     * 页签内容分发：**入参 = 该份内容对应的页签字号**（不是宿主的当前值）——
     * 翻页器逐页惰性组合，两页天然各自渲染自己的数据。
     * 单页形态（`tabs == null`）下字号恒 [selectedTab]、零额外容器。
     *
     * **硬约束（2026-10-25 用户逐帧取证）**：内容里若按宿主的 [selectedTab]（或 VM 里由它派生的
     * 唯一投影）取数，切页瞬间该值已变，两份内容会同时变成新页签的数据 ⇒ 滑动时内容原地蒸发/提前
     * 冒出再滑一段空动画。故调用方必须让数据**按页签可寻址**（多份数据 Map，用本回调入参取自己
     * 那一份）；单栏为空是合法独立态，不得回落到另一栏。
     */
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

    // 键盘在场 = 编辑态：横拖整体让位（见 KDoc「手势红线改运行时规则」）。
    // 这是唯一的运行时闸，且与页面身份无关——所有页签页同一套规则。
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // 唯一位置源：页签形态恒为 pagerState 的连续坐标；内容与药丸同读，无先后。
    val pagerState = if (tabs != null) {
        rememberPagerState(initialPage = selectedTab, pageCount = { tabs.size })
    } else {
        null
    }
    val tabPosition = pagerState?.let { state ->
        remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
    }
    val sync = remember { SwipeTabSync() }

    // ── 气泡横拖 = 位置的第二个写入口（2026-11-01 改「拖滑块」语义）──
    // 手指走一格 = 一页（药丸自己按格距换算），方向与胶囊一致；拖动中把增量写进 pager
    // （内容 1:1 跟随），松手按「就近 + 甩动」吸附。不再复用 scrollable——那是「拖内容」语义，
    // 方向相反、尺度差约 3 倍（一格 ≈ 0.32 页），表现为「手指到了、气泡没到，松手还弹回去」。
    var pageWidthPx by remember { mutableFloatStateOf(0f) }
    val dragScope = rememberCoroutineScope()
    val dragDeltas = remember { Channel<Float>(Channel.UNLIMITED) }
    // 单消费者串行写入：并发 scroll 会互相取消（MutatePriority 一样高）
    LaunchedEffect(pagerState, dragDeltas) {
        val state = pagerState ?: return@LaunchedEffect
        for (pixels in dragDeltas) state.scroll { scrollBy(pixels) }
    }
    val dragEnabled = pagerState != null && !keyboardVisible
    val onPositionDrag: ((Float) -> Unit)? = if (dragEnabled) {
        { deltaPages ->
            val width = pageWidthPx
            if (width > 0f) dragDeltas.trySend(deltaPages * width)
        }
    } else {
        null
    }
    val onPositionDragEnd: ((Int) -> Unit)? = if (dragEnabled) {
        { targetPage ->
            sync.onDragEnd()
            val state = pagerState
            val last = (tabs?.lastIndex ?: 0).coerceAtLeast(0)
            if (state != null) {
                dragScope.launch { state.animateScrollToPage(targetPage.coerceIn(0, last)) }
            }
        }
    } else {
        null
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = topBarActions,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                // 页宽 = 内容视口宽（每页 fillMaxSize）：气泡拖动按它把「页」换成 pager 像素
                .onSizeChanged { pageWidthPx = it.width.toFloat() }
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            // 水平页边距只加在内容上——底栏自己只吃一份 pageSideInset，否则两层叠加会把药丸挤窄
            // （2026-10-22 修复：提供商与记忆页底栏宽度不一致）。
            // **页边距是排版留白、不是动画裁剪边界（2026-10-24 用户裁定「纸」语义）**：
            // 页签形态下沉到滑动页内部（随内容一起滑），裁剪框由翻页器管，边距带不静止。
            val outerSidePadding =
                if (horizontalPadding && tabs == null) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
            val pageSidePadding =
                if (horizontalPadding && tabs != null) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(outerSidePadding),
            ) {
                if (pagerState == null) {
                    // 单页形态：逐字保持旧行为（无页签条、无额外容器）
                    content(selectedTab)
                } else {
                    // 页签形态：位置由 pagerState 持有，视口恒定、页间物理横滑。
                    // 键盘在场时只关「手指横拖」，点药丸照旧可换页（编辑中也能切）。
                    SwipeableTabsContent(
                        pagerState = pagerState,
                        tabs = tabs.orEmpty(),
                        selectedTab = selectedTab,
                        onTabSelect = onTabSelect,
                        pageSidePadding = pageSidePadding,
                        sync = sync,
                        userScrollEnabled = !keyboardVisible,
                        content = content,
                    )
                }
            }
            tabs?.let {
                TabsBottomBar(
                    tabs = it,
                    selectedTab = selectedTab,
                    onTabSelect = onTabSelect,
                    leading = bottomBarLeading,
                    trailing = bottomBarTrailing,
                    position = tabPosition,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsTabsPagePreview() {
    MineChatTheme {
        SettingsTabsPage(
            title = "条目详情",
            tabs = listOf("基础", "激活", "其他"),
            selectedTab = 0,
            onTabSelect = {},
            onBack = {},
            horizontalPadding = true,
        ) { _ ->
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = "名称", value = "示例条目", onValueChange = {})
                EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 6)
            }
        }
    }
}

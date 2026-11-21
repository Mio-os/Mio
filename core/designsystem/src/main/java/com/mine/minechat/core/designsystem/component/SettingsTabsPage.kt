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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidColor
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
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NavBarMode
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// 页签式设置/编辑页统一骨架：折叠顶栏 + 悬浮底部页签条 + 页签内滚内容区；
// 位置唯一源 = pagerState 连续坐标，骨架统一消费 IME inset（页面禁自行处理键盘、禁手搭 Scaffold）。
// 骨架无左右框（2026-11-13 拆 horizontalPadding）：水平边距一律由页面内容自管——
// 骨架只出上（顶栏）/下（页签条避让）两向，内容左右全出血，滑到边上也能完整显示。
@Composable
fun SettingsTabsPage(
    title: String,
    onBack: () -> Unit,
    tabs: List<String>? = null,
    selectedTab: Int = 0,
    onTabSelect: (Int) -> Unit = {},
    topBarActions: @Composable RowScope.() -> Unit = {},
    // 底部条左侧动作圆（null = 无；非空时药丸收窄、与圆并排）
    bottomBarLeading: (@Composable () -> Unit)? = null,
    // 底部条右侧动作圆（null = 无；非空时药丸收窄、与圆并排）
    bottomBarTrailing: (@Composable () -> Unit)? = null,
    maxVisibleTabs: Int = DefaultVisibleTabs,
    contentSwipeEnabled: Boolean = true,
    // 页签内容分发：入参 = 该份内容对应的页签字号，数据必须按页签可寻址，
    // 禁止按宿主 selectedTab 取数（切页瞬间两页会同时变成新页签数据）
    content: @Composable ColumnScope.(Int) -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

    // 键盘在场 = 编辑态：横拖整体让位（唯一运行时闸，与页面身份无关）
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    // 唯一位置源：内容与药丸同读 pagerState 连续坐标
    val pagerState = if (tabs != null) {
        rememberPagerState(initialPage = selectedTab, pageCount = { tabs.size })
    } else {
        null
    }
    val tabPosition = pagerState?.let { state ->
        remember(state) { derivedStateOf { state.currentPage + state.currentPageOffsetFraction } }
    }
    val sync = remember { SwipeTabSync() }

    // 气泡横拖 = 位置的第二个写入口（「拖滑块」语义）：手指走一格 = 一页，
    // 拖动中增量写进 pager，松手按「就近 + 甩动」吸附
    var pageWidthPx by remember { mutableFloatStateOf(0f) }
    val dragScope = rememberCoroutineScope()
    val dragDeltas = remember { Channel<Float>(Channel.UNLIMITED) }
    // 单消费者串行写入：并发 scroll 会互相取消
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
        containerColor = solidColor(SchemeColorSlot.SurfaceContainer),
        topBar = {
            SettingsCollapsingTopBar(
                title = title,
                onBack = onBack,
                topAppBarState = topAppBarState,
                actions = topBarActions,
            )
        },
    ) { innerPadding ->
        val pageBg = solidColor(SchemeColorSlot.SurfaceContainer)
        val glassBackdrop = if (tabs != null && LocalNavBarMode.current == NavBarMode.Glass) {
            rememberLayerBackdrop {
                drawRect(pageBg)
                drawContent()
            }
        } else null
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                // 页宽 = 内容视口宽：气泡拖动按它把「页」换成 pager 像素
                .onSizeChanged { pageWidthPx = it.width.toFloat() }
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            // 骨架无左右框：水平边距由各页 content 自管；底栏药丸自己只吃一份 pageSideInset
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier),
            ) {
                if (pagerState == null) {
                    // 单页形态：无页签条、无额外容器
                    content(selectedTab)
                } else {
                    // 页签形态：键盘在场时只关「手指横拖」，点药丸照旧可换页
                    SwipeableTabsContent(
                        pagerState = pagerState,
                        tabs = tabs.orEmpty(),
                        selectedTab = selectedTab,
                        onTabSelect = onTabSelect,
                        sync = sync,
                        userScrollEnabled = contentSwipeEnabled && !keyboardVisible,
                        content = content,
                    )
                }
            }
            tabs?.let {
                TabsBottomBar(
                    tabs = it,
                    maxVisible = maxVisibleTabs,
                    selectedTab = selectedTab,
                    onTabSelect = onTabSelect,
                    leading = bottomBarLeading,
                    trailing = bottomBarTrailing,
                    position = tabPosition,
                    onPositionDrag = onPositionDrag,
                    onPositionDragEnd = onPositionDragEnd,
                    glassBackdrop = glassBackdrop,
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
        ) { _ ->
            // 骨架无框：预览内容自管水平边距（正式页面同款口径）
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pageSideInset)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                EditorTextField(label = "名称", value = "示例条目", onValueChange = {})
                EditorTextField(label = "内容", value = "多行文本", onValueChange = {}, minLines = 6)
            }
        }
    }
}

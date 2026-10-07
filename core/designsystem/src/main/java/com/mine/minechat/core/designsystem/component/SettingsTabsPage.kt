package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 页签式设置/编辑页统一骨架：折叠顶栏 + **底部页签条** + 页签内滚内容区。
 * 与 [SettingsPage]（整页单滚动）同族互补：需要「页签固定，各页签独立滚动」时用本骨架
 * （预设详情 / 预设条目编辑 / 世界书条目编辑 / 知识库详情 / 工作环境详情五页共用，两次法则上提）。
 *
 * **2026-10-07 批一（用户拍板底部化）**：页签条自「调用方 content 首行自放」迁至 Scaffold
 * bottomBar——[tabs]/[selectedTab]/[onTabSelect] 升为骨架参数，调用方 content 不再放
 * [SegmentTabRow]（原「content 首行自放」形态退役）。人因学依据：拇指可达区（底部页签
 * 单手可及）+ 视线热区（chrome 移出阅读焦点区）+ 消滚动位移（原页签条随折叠顶栏中途
 * 上移一次的怪感来源就此铲除）。**[tabs] 传 null = 单页形态**（无底部页签条——世界书
 * 详情 2026-09-18 页签合并后的单页借用同款）。
 *
 * **键盘沉降（编辑页硬前提）**：键盘弹出时页签条沉降隐藏、收起浮回（见 [TabsBottomBar]），
 * 内容区视口压缩照旧由 imePadding 承担——「打字时键盘独占底部」而非与页签抢地盘。
 *
 * **键盘不变量（硬约束）**：骨架在 padding(innerPadding) 之后统一消费 IME inset
 * （imePadding）——键盘弹出时内容视口真实压缩，[CursorFollowTextField] 的外层
 * bringIntoView 顶起协议以此为物理前提。页面禁止自行处理键盘 inset、禁止绕开公共
 * 骨架手搭 Scaffold（历史缺陷：四页手搭骨架全部漏掉 imePadding，Scaffold 的
 * innerPadding 又不含 IME，键盘直接盖住多行输入框）。
 *
 * 「页签 → 内容」分发由调用方在 [content] 内给出（tabBody weight(1f) 占满剩余高度）；
 * [horizontalPadding] = true 时整列带页边距；页签条的水平页边距与手势条避让由骨架统一给
 * （调用方无需再给 [SegmentTabRow] 传 modifier）。
 * [snackbarHost] 零参 lambda 直传 Scaffold 同名槽（SettingsPage 2026-10-02 同款扩展）：
 * 需要提示条的页签页自持 [AppSnackbarState]、槽内写 `{ AppSnackbarHost(snackbarState) }`，
 * 不因此手搭 Scaffold。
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
    snackbarHost: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val topAppBarState = rememberSettingsTopAppBarState()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(topAppBarState)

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
        bottomBar = {
            tabs?.let {
                TabsBottomBar(tabs = it, selectedTab = selectedTab, onTabSelect = onTabSelect)
            }
        },
        snackbarHost = snackbarHost,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .then(
                    if (horizontalPadding) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
                ),
            content = content,
        )
    }
}

/**
 * 底部页签条：[SegmentTabRow] 胶囊 + 手势条避让（navigationBarsPadding）+ 水平页边距。
 * **键盘沉降**：组合期读 IME inset（快照态，弹/收触发重组——ComposerBar 同款口径），
 * 键盘弹出即沉降隐藏（编辑时键盘独占底部），收起浮回；Scaffold 量 bar 实测高度入
 * innerPadding，沉降时高度归零、内容自动回收，无「骑键盘头/被盖」两种旧病。
 */
@Composable
private fun TabsBottomBar(
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        SegmentTabRow(
            tabs = tabs,
            selected = selectedTab,
            onSelect = onTabSelect,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Dimens.pageSideInset)
                .padding(top = Dimens.spacingXs, bottom = Dimens.spacingS),
        )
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
        ) {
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

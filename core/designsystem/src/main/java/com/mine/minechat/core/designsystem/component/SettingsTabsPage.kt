package com.mine.minechat.core.designsystem.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 页签式设置/编辑页统一骨架：折叠顶栏 + **悬浮底部页签条** + 页签内滚内容区。
 * 与 [SettingsPage]（整页单滚动）同族互补：需要「页签固定，各页签独立滚动」时用本骨架
 * （预设详情 / 预设条目编辑 / 世界书条目编辑 / 知识库详情 / 工作环境详情五页共用，两次法则上提）。
 *
 * **2026-10-07 批一（用户拍板底部化）**：页签条自「调用方 content 首行自放」迁至底部。
 * **同日批二修正（用户反馈「覆盖型不对」）**：Scaffold bottomBar 槽位型（压矮内容区，
 * 页签「占地」）→ **悬浮覆盖型**——content 全高（fillMaxSize），[SegmentTabRow] 药丸
 * 浮于内容之上（动态撑开：左右 pageSideInset 边距内 fillMaxWidth、分段 weight 等分，
 * BottomCenter overlay + 投影），**内容从条底下穿过**
 * （列表条目滚动时从条背后经过——世界书悬浮「添加条目」按钮同款语义，用户参照主聊天页
 * 悬浮工具条）。**宿主滚动容器底部避让规约：content 里各 tab 的列表/表单滚动容器
 * bottom contentPadding / padding = `Dimens.segmentTabClearance`**（最后内容静止时露在
 * 条上方；世界书详情悬浮「添加条目」按钮仍用 fabClearance，两 token 分工）。
 * [tabs]/[selectedTab]/[onTabSelect] 为骨架参数；**tabs 传 null = 单页形态**（无底部
 * 页签条——世界书详情 2026-09-18 页签合并后的单页借用同款）。
 *
 * **两侧动作圆（2026-10-22 提供商页）**：[bottomBarLeading] / [bottomBarTrailing] 非空时，
 * 底部条从「药丸撑满」变 `[圆 · 药丸(weight) · 圆]` 一行（圆尺寸/间距取 `Dimens.segmentTabAction*`）；
 * 两者全 null 时行为与旧版逐字一致（其余页签页零变化）。动作圆由调用方自绘，本骨架只管排布。
 * 键盘沉降对本行同样生效（整条一起隐藏，调用方不需要额外处理）。
 *
 * **键盘沉降（编辑页硬前提）**：键盘弹出时悬浮条沉降隐藏、收起浮回（见 [TabsBottomBar]），
 * 内容区视口压缩照旧由 imePadding 承担——「打字时键盘独占底部」而非与条抢地盘。
 *
 * **键盘不变量（硬约束）**：骨架在 padding(innerPadding) 之后统一消费 IME inset
 * （imePadding）——键盘弹出时内容视口真实压缩，[CursorFollowTextField] 的外层
 * bringIntoView 顶起协议以此为物理前提。页面禁止自行处理键盘 inset、禁止绕开公共
 * 骨架手搭 Scaffold（历史缺陷：四页手搭骨架全部漏掉 imePadding，Scaffold 的
 * innerPadding 又不含 IME，键盘直接盖住多行输入框）。
 *
 * 「页签 → 内容」分发由调用方在 [content] 内给出（tabBody weight(1f) 占满剩余高度）；
 * [horizontalPadding] = true 时**只给内容列**加 pageSideInset（底栏不参与——它自己只吃一份，
 * 否则两层叠加会把药丸挤窄，2026-10-22 修复）。悬浮条自身 wrap 居中（navigationBarsPadding
 * 手势条避让由骨架统一给）。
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
    /** 底部条左侧动作圆（null = 无；非空时药丸收窄、与圆并排）。 */
    bottomBarLeading: (@Composable () -> Unit)? = null,
    /** 底部条右侧动作圆（null = 无；非空时药丸收窄、与圆并排）。 */
    bottomBarTrailing: (@Composable () -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
    /**
     * 页签内容切换动效（**公共词汇表，页面只传值**，见 [TabContentTransition]）：
     * **默认 [TabContentTransition.Slide]**（2026-10-23 用户令「真正的左右滑动、像手机翻屏那样衔接」——
     * 当前屏整幅移出、新屏贴边整幅跟进，两屏同速同向、无淡化）；可显式改
     * [TabContentTransition.SharedAxisX]（含蓄版）/ [TabContentTransition.FadeThrough]（穿透）/
     * [TabContentTransition.Fade] / [TabContentTransition.None]。
     */
    contentTransition: TabContentTransition = TabContentTransition.Slide,
    /**
     * 页签内容分发：**入参 = 该份内容对应的页签字号**（不是宿主的当前值）——
     * 动画期间离场的那一份收到旧字号、进场的那一份收到新字号，两边各自渲染才算真淡换。
     * 单页形态（`tabs == null`）下字号恒 [selectedTab]、零动画、零额外容器。
     *
     * **硬约束（2026-10-25 用户逐帧取证）**：`Slide` 的「两张胶片无缝衔接」**只在两份副本
     * 各自渲染自己的数据时成立**——内容里若按宿主的 [selectedTab]（或 VM 里由它派生的唯一投影）
     * 取数，点击瞬间该值已变，**离场页会在第一帧就被换成新页签的数据**：左→右时旧页内容原地
     * 蒸发、右→左时新页内容提前冒出，然后才滑一段空动画。故调用方必须让数据**按页签可寻址**
     * （多份数据 Map，用本回调入参取自己那一份）；单栏为空是合法独立态，不得回落到另一栏。
     */
    content: @Composable ColumnScope.(Int) -> Unit,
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
        snackbarHost = snackbarHost,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            // content 全高：内容可滚进悬浮条背后（「穿过」效果），tabBody weight(1f) 语义保留
            // 水平页边距只加在内容上——底栏自己只吃一份 pageSideInset，否则两层叠加会把药丸挤窄
            // （2026-10-22 修复：提供商与记忆页底栏宽度不一致）。
            //
            // **页边距是排版留白，不是动画裁剪边界（2026-10-24 用户裁定「纸」语义）**：
            // 页签形态下它下沉到**滑动页内部**（随内容一起走），裁剪框回到整屏——
            // 旧版挂在 AnimatedContent 外侧，使 clipToBounds 的矩形 = 内容列（屏宽−32dp），
            // 16dp 边距带静止不动，观感是「四周被一圈框框住、像被裁了」。
            // 单页形态无动画无裁剪，边距仍挂外层，行为逐字不变。
            val outerSidePadding =
                if (horizontalPadding && tabs == null) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
            val pageSidePadding =
                if (horizontalPadding && tabs != null) Modifier.padding(horizontal = Dimens.pageSideInset) else Modifier
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(outerSidePadding),
            ) {
                if (tabs == null) {
                    // 单页形态：逐字保持旧行为（无动画、无额外容器）
                    content(selectedTab)
                } else {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = { tabContentTransform(contentTransition) },
                        contentAlignment = Alignment.TopStart,
                        label = "settingsTabsContent",
                        // clipToBounds 只负责「不画到屏外」：整屏宽的裁切盒，滑动页整幅进出
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds(),
                    ) { animatedTab ->
                        // 内层 Column 提供 ColumnScope：调用方的 tabBody weight(1f) 照旧求值
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(pageSidePadding),
                        ) {
                            content(animatedTab)
                        }
                    }
                }
            }
            tabs?.let {
                TabsBottomBar(
                    tabs = it,
                    selectedTab = selectedTab,
                    onTabSelect = onTabSelect,
                    leading = bottomBarLeading,
                    trailing = bottomBarTrailing,
                )
            }
        }
    }
}

/**
 * 悬浮底部页签条：[SegmentTabRow] 药丸 wrap 居中（BottomCenter overlay）+ 手势条避让 +
 * 离底间距。**键盘沉降**：组合期读 IME inset（快照态，弹/收触发重组——ComposerBar
 * 同款口径），键盘弹出即沉降隐藏（编辑时键盘独占底部），收起浮回。内容避让不在此层——
 * 宿主滚动容器自持 `Dimens.segmentTabClearance` 底距（见骨架 KDoc 规约）。
 */
@Composable
private fun BoxScope.TabsBottomBar(
    tabs: List<String>,
    selectedTab: Int,
    onTabSelect: (Int) -> Unit,
    leading: (@Composable () -> Unit)?,
    trailing: (@Composable () -> Unit)?,
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    AnimatedVisibility(
        visible = !keyboardVisible,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val barPadding = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                bottom = Dimens.segmentTabBottomMargin,
            )
        if (leading == null && trailing == null) {
            SegmentTabRow(
                tabs = tabs,
                selected = selectedTab,
                onSelect = onTabSelect,
                // 动态撑开（用户令「别写死」）：左右各留 pageSideInset 屏幕边距（与页面内容对齐），
                // 药丸在该范围内撑满、分段等分；底边距 segmentTabBottomMargin（人因学：12dp 贴底
                // 被用户判「太低」，28dp 脱离拇指遮挡区、悬浮感成立）；浮于手势条上方
                modifier = barPadding,
            )
        } else {
            // 两侧动作圆：药丸收窄到中间 weight，圆与药丸同高、同底边距
            Row(
                modifier = barPadding,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.segmentTabActionGap),
            ) {
                leading?.invoke()
                SegmentTabRow(
                    tabs = tabs,
                    selected = selectedTab,
                    onSelect = onTabSelect,
                    modifier = Modifier.weight(1f),
                )
                trailing?.invoke()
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

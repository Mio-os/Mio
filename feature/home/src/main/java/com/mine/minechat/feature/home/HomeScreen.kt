package com.mine.minechat.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.home.component.HomeBottomBar
import com.mine.minechat.feature.home.component.HomeDashboard
import org.koin.androidx.compose.koinViewModel

// 页签滑动时长（私有常量，集中声明 ui-rules §3.7）
private const val tabSlideMillis = 260       // 主页 ↔ 设置 内容区左右滑动时长

/**
 * 主页**页签容器**（双击聊天输入栏居中胶囊进入，2026-09-20 用户拍板）。
 *
 * 2026-09-23 用户拍板「setting 归 home」第二步：home 由「主页一页」升级为**双页签容器**
 * （[HomeTab]：主页 / 设置），两页签**共用一条常驻底栏** —— 底栏在页签切换之外（悬浮盖板，
 * 恒定不动），只让内容区左右滑动；设置页签的「设置」标题与返回箭头已按用户明令铲除，
 * 进出唯一通道 = 底栏两槽。
 *
 * 转场（2026-09-22 用户拍板真换页）：整个容器仍是 nav3 一等路由页（`HomeRoute`，SinglePane），
 * 缩放/淡入由 app 壳 `HomeZoomPane` 编排（本页零转场感知）；中间 + 点按 = 出栈回聊天页。
 *
 * 2026-10-19 用户拍板③「悬浮」：底栏从「占布局的末行」改为**叠在内容之上的悬浮盖板**
 * （复刻聊天页输入栏的悬浮布局、明确不要 haze 透光）——页签内容**全出血铺满到屏底**，
 * 从栏底滚过；[settingsSlot] 因此多收一个 [Dp] 参数（悬浮底栏总高），设置页签按它垫
 * 滚动末端内衬，最后一项才能滚出栏顶之上。
 *
 * [settingsSlot] 是**架构接缝**：设置页实现留在 feature/settings，feature/home 不认识它
 * （禁止 feature 间互依赖）——由 app 壳注入，app 是唯一同时认识两边的模块。
 */
@Composable
fun HomeScreen(
    viewModel: HomeViewModel = koinViewModel(),
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit = { },
    onPlusClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.Home) }
    // 页签是 home 的**内部状态**，nav3 只认外层栈 ⇒ 在设置页签按系统返回必须先切回主页页签，
    // 否则会直接 pop 掉 home（体感是「返回键跳去了聊天页」）。enabled 门控：在主页页签时
    // 本回调不接管，返回键照旧交给 nav3 出栈。
    // 栈顶门（2026-10-16 手势被吞根治）：push 设置子页的转场期间本页仍在组合、本回调仍
    // enabled——返回手势会被它抢去执行不可见的页签切换（手势被吞，pop 后落错页签）。
    // 以 [LocalNavForeground]（app 壳逐 entry 提供）加门：非栈顶立即禁用，手势落回 nav3。
    BackHandler(enabled = selectedTab != HomeTab.Home && LocalNavForeground.current) { selectedTab = HomeTab.Home }
    HomeFamilyContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onPlusClick = onPlusClick,
        settingsSlot = settingsSlot,
    )
}

/**
 * 页签容器内容（无状态纯函数）：内容区全出血铺满 + 底栏悬浮吸底（盖在内容之上）。
 *
 * 底栏放在 [AnimatedContent] **之外**是刻意的：栏必须像底部导航一样**恒定不动**，
 * 若放进滑动区，两页签各画一条栏会在切换时「两条栏对滑」，观感是两个页面而不是两个页签。
 * 2026-10-19 起底栏再升为**悬浮盖板**（用户拍板③，复刻聊天页输入栏悬浮布局、不要 haze 透光）：
 * 内容不再让位给栏——全出血铺到屏底，从栏底滚过，网兜缝里看得见列表滚动；
 * 页签内容按 [bottomOverlayInset]（栏内容 64 + 导航条 inset）自垫滚动末端内衬。
 */
@Composable
internal fun HomeFamilyContent(
    uiState: HomeUiState,
    selectedTab: HomeTab,
    onTabSelect: (HomeTab) -> Unit,
    onPlusClick: () -> Unit,
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit,
) {
    // 悬浮底栏总高（栏内容 + 导航条 inset）：只读一次组合值，传给页签内容当滚动末端内衬量
    val bottomOverlayInset = homeBottomBarHeight +
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = { tabSlide() },
            modifier = Modifier.fillMaxSize(),
            label = "homeTab",
        ) { tab ->
            when (tab) {
                HomeTab.Home -> HomeDashboard(state = uiState)
                HomeTab.Settings -> settingsSlot(bottomOverlayInset)
            }
        }
        // 悬浮底栏：叠在页签内容之上吸底（网兜形状 Grain 面 + 独立 + 圆，见 HomeBottomBar）
        HomeBottomBar(
            selectedTab = selectedTab,
            onHomeClick = { onTabSelect(HomeTab.Home) },
            onPlusClick = onPlusClick,
            onSettingsClick = { onTabSelect(HomeTab.Settings) },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

/**
 * 页签方向感：**按枚举序**判前进/后退（设置在后 ⇒ 主页→设置是新页从右入、设置→主页是反向），
 * 与 nav3 的 Push/Pop 同向，用户「左右滑动」的预期对齐。
 *
 * **两页必须滑满全幅（2026-09-24 修正，勿再打折扣）**：同一 tween、同一进度下，离场页右缘
 * `W - Wp` 与进场页左缘 `W - Wp` 恰好**严丝合缝拼接** —— 全程零重叠、零残影，转场结束那一刻
 * 离场页正好整体出界，`AnimatedContent` 撤下它不可见。
 *
 * 早先给其中一页的位移打三折（`it / 3`）是错的，两个方向各坏一半：
 * - 主页→设置（只折离场页）：p=1 时离场页仍有 2/3 留在屏内且与进场页**重叠 2Wp/3 宽**，
 *   被撤下即硬切 —— 用户看到的「主页残影残留、然后瞬间消失」；
 * - 设置→主页（只折进场页）：进场页第一帧就有 2/3 已经在位，只飘最后 1/3 ——
 *   用户看到的「更像是直接贴上去了」。
 *
 * 参照物：app 壳 `NavTransitions.Push` 离场也只走 `-it/2`，但它**配了 `fadeOut()`**，
 * 离场页在转场结束前已淡到 0，故撤下不可见。**那个手法不能只抄一半**——没有 fade 的半个位移
 * 必然硬切。（另一种救法是补 `fadeOut()` 保留视差，但配不透明进场页即变 cover 效果，
 * 正是本次要消除的观感，故不取。）
 */
private fun AnimatedContentTransitionScope<HomeTab>.tabSlide(): ContentTransform {
    val spec = tween<IntOffset>(tabSlideMillis, easing = FastOutSlowInEasing)
    return if (targetState.ordinal > initialState.ordinal) {
        slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it }
    } else {
        slideInHorizontally(spec) { -it } togetherWith slideOutHorizontally(spec) { it }
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun HomeFamilyContentPreview() {
    MineChatTheme {
        HomeFamilyContent(
            uiState = HomeUiState(isLoading = false, todayTokens = 1_284_300, totalTokens = 8_432_100),
            selectedTab = HomeTab.Home,
            onTabSelect = {},
            onPlusClick = {},
            settingsSlot = { _ ->
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            },
        )
    }
}
package com.mine.mio.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalTopLevelGlassBackdrop
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageStats
import com.mine.mio.feature.home.component.HomeBottomBar
import com.mine.mio.feature.home.component.HomeDashboard
import com.mine.mio.feature.home.component.rememberHomeTabSwitchState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import org.koin.androidx.compose.koinViewModel

@Composable
fun HomeScreen(
    petsSlot: @Composable (Dp, Boolean) -> Unit,
    viewModel: HomeViewModel = koinViewModel(),
    creationSlot: @Composable (Dp) -> Unit = {},
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit = { },
    onPlusClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState(initialPage = HomeTab.Home.ordinal, pageCount = { HomeTab.entries.size })
    val tabSwitch = rememberHomeTabSwitchState(pagerState)
    // 非主页页签按返回先回到主页；非栈顶（转场期）禁用，手势落回 nav3
    BackHandler(enabled = tabSwitch.selectedTab != HomeTab.Home && LocalNavForeground.current) {
        tabSwitch.selectTab(HomeTab.Home)
    }
    HomeFamilyContent(
        uiState = uiState,
        pagerState = pagerState,
        selectedTab = tabSwitch.selectedTab,
        contentAlpha = tabSwitch.contentAlpha,
        pagerPosition = tabSwitch.barPosition,
        onTabSelect = tabSwitch.selectTab,
        onPlusClick = onPlusClick,
        onRangeSelect = viewModel::onRangeSelect,
        onTrendMetricSelect = viewModel::onTrendMetricSelect,
        onTrendWindowSelect = viewModel::onTrendWindowSelect,
        onBreakdownTabSelect = viewModel::onBreakdownTabSelect,
        petsSlot = petsSlot,
        settingsSlot = settingsSlot,
        creationSlot = creationSlot,
    )
}

// 页签容器内容：手势横滑 1:1 跟手推屏、点底栏干脆淡切不闪中间页；底栏悬浮吸底盖在内容之上
@Composable
internal fun HomeFamilyContent(
    uiState: HomeUiState,
    pagerState: PagerState = rememberPagerState(pageCount = { HomeTab.entries.size }),
    selectedTab: HomeTab = HomeTab.entries[pagerState.currentPage],
    contentAlpha: () -> Float = { 1f },
    pagerPosition: () -> Float = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
    onTabSelect: (HomeTab) -> Unit,
    onPlusClick: () -> Unit,
    onRangeSelect: (HomeRange) -> Unit = {},
    onTrendMetricSelect: (HomeTrendMetric) -> Unit = {},
    onTrendWindowSelect: (HomeTrendWindow) -> Unit = {},
    onBreakdownTabSelect: (HomeBreakdownTab) -> Unit = {},
    petsSlot: @Composable (Dp, Boolean) -> Unit,
    creationSlot: @Composable (Dp) -> Unit = {},
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    // 切离当前页签即清焦点，避免 beyondViewportPageCount=1 屏外输入框在退后台重进时重新唤起键盘
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { focusManager.clearFocus() }
    }
    val keyboardVisible = WindowInsets.ime.getBottom(density) > 0
    val bottomOverlayInset = homeBottomBarTotalInset +
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
    val glassBackdrop = if (LocalSurfaceEngine.current.isGlass) {
        rememberLayerBackdrop {
            drawRect(pageBg)
            drawContent()
        }
    } else null
    Box(modifier = Modifier.fillMaxSize()) {
        // 底色与玻璃采样源留在淡出层外，避免切页淡出瞬间露底或折射闪断
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBg)
                .then(if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier),
        ) {
            CompositionLocalProvider(LocalTopLevelGlassBackdrop provides glassBackdrop) {
                HorizontalPager(
                    state = pagerState,
                    beyondViewportPageCount = 1,
                    userScrollEnabled = !keyboardVisible,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = contentAlpha() },
                ) { page ->
                    when (HomeTab.entries[page]) {
                        HomeTab.Home -> HomeDashboard(
                            state = uiState,
                            bottomInset = bottomOverlayInset,
                            onRangeSelect = onRangeSelect,
                            onTrendMetricSelect = onTrendMetricSelect,
                            onTrendWindowSelect = onTrendWindowSelect,
                            onBreakdownTabSelect = onBreakdownTabSelect,
                        )
                        HomeTab.Pets -> petsSlot(bottomOverlayInset, pagerState.settledPage == page)
                        HomeTab.Creation -> creationSlot(bottomOverlayInset)
                        HomeTab.Settings -> settingsSlot(bottomOverlayInset)
                    }
                }
            }
        }
        // 悬浮底栏：叠在页签内容之上吸底，玻璃模式透镜随 pagerPosition 实时跟手
        HomeBottomBar(
            selectedTab = selectedTab,
            onHomeClick = { onTabSelect(HomeTab.Home) },
            onPetsClick = { onTabSelect(HomeTab.Pets) },
            onPlusClick = onPlusClick,
            onCreationClick = { onTabSelect(HomeTab.Creation) },
            onSettingsClick = { onTabSelect(HomeTab.Settings) },
            glassBackdrop = glassBackdrop,
            pagerPosition = pagerPosition,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun HomeFamilyContentPreview() {
    MioTheme {
        HomeFamilyContent(
            uiState = HomeUiState(
                isLoading = false,
                stats = UsageStats(
                    today = UsageMetrics(promptTokens = 920_000, completionTokens = 364_300, cachedTokens = 410_000, userMessages = 23, assistantMessages = 23, requestCount = 31),
                ),
            ),
            petsSlot = { _, _ -> },
            onTabSelect = {},
            onPlusClick = {},
            settingsSlot = { _ ->
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            },
        )
    }
}

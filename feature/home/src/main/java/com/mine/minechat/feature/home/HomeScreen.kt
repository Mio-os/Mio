package com.mine.minechat.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.component.TabPagerScrollSpec
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.feature.home.component.HomeBottomBar
import com.mine.minechat.feature.home.component.HomeDashboard
import kotlinx.coroutines.launch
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
    val scope = rememberCoroutineScope()
    val selectedTab = HomeTab.entries[pagerState.currentPage]
    // 非主页页签按返回先滑回主页；非栈顶（转场期）禁用，手势落回 nav3
    BackHandler(enabled = selectedTab != HomeTab.Home && LocalNavForeground.current) {
        scope.launch { pagerState.animateScrollToPage(HomeTab.Home.ordinal, animationSpec = TabPagerScrollSpec) }
    }
    val pagerPosition = remember(pagerState) {
        derivedStateOf { pagerState.currentPage + pagerState.currentPageOffsetFraction }
    }
    HomeFamilyContent(
        uiState = uiState,
        pagerState = pagerState,
        selectedTab = selectedTab,
        pagerPosition = { pagerPosition.value },
        onTabSelect = { tab -> scope.launch { pagerState.animateScrollToPage(tab.ordinal, animationSpec = TabPagerScrollSpec) } },
        onPlusClick = onPlusClick,
        petsSlot = petsSlot,
        settingsSlot = settingsSlot,
        creationSlot = creationSlot,
    )
}

// 页签容器内容：HorizontalPager 支持内容区左右手势跟手翻页 + 键盘在场自动关横滑；底栏悬浮吸底盖在内容之上
@Composable
internal fun HomeFamilyContent(
    uiState: HomeUiState,
    pagerState: androidx.compose.foundation.pager.PagerState = rememberPagerState(pageCount = { HomeTab.entries.size }),
    selectedTab: HomeTab = HomeTab.entries[pagerState.currentPage],
    pagerPosition: () -> Float = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
    onTabSelect: (HomeTab) -> Unit,
    onPlusClick: () -> Unit,
    petsSlot: @Composable (Dp, Boolean) -> Unit,
    creationSlot: @Composable (Dp) -> Unit = {},
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit,
) {
    val density = LocalDensity.current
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
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = !keyboardVisible,
            modifier = Modifier
                .fillMaxSize()
                .then(if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier),
        ) { page ->
            when (HomeTab.entries[page]) {
                HomeTab.Home -> HomeDashboard(state = uiState, bottomInset = bottomOverlayInset)
                HomeTab.Pets -> petsSlot(bottomOverlayInset, pagerState.settledPage == page)
                HomeTab.Creation -> creationSlot(bottomOverlayInset)
                HomeTab.Settings -> settingsSlot(bottomOverlayInset)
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
    MineChatTheme {
        HomeFamilyContent(
            uiState = HomeUiState(isLoading = false, todayTokens = 1_284_300, totalTokens = 8_432_100),
            petsSlot = { _, _ -> },
            onTabSelect = {},
            onPlusClick = {},
            settingsSlot = { _ ->
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            },
        )
    }
}

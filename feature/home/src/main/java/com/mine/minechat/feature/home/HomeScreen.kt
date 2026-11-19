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
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.mine.minechat.core.designsystem.component.LocalNavBarMode
import com.mine.minechat.core.designsystem.component.LocalNavForeground
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.NavBarMode
import com.mine.minechat.feature.home.component.HomeBottomBar
import com.mine.minechat.feature.home.component.HomeDashboard
import org.koin.androidx.compose.koinViewModel

// 页签滑动时长（私有常量，集中声明）
private const val tabSlideMillis = 260       // 主页 ↔ 设置 内容区左右滑动时长

@Composable
fun HomeScreen(
    petsSlot: @Composable () -> Unit,
    viewModel: HomeViewModel = koinViewModel(),
    creationSlot: @Composable (Dp) -> Unit = {},
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit = { },
    onPlusClick: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(HomeTab.Home) }
    // 设置页签按返回先切回主页页签；非栈顶（转场期）禁用，手势落回 nav3
    BackHandler(enabled = selectedTab != HomeTab.Home && LocalNavForeground.current) { selectedTab = HomeTab.Home }
    HomeFamilyContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onPlusClick = onPlusClick,
        petsSlot = petsSlot,
        settingsSlot = settingsSlot,
        creationSlot = creationSlot,
    )
}

// 页签容器内容（无状态）：内容区全出血铺满，底栏悬浮吸底盖在内容之上
@Composable
internal fun HomeFamilyContent(
    uiState: HomeUiState,
    selectedTab: HomeTab,
    onTabSelect: (HomeTab) -> Unit,
    onPlusClick: () -> Unit,
    petsSlot: @Composable () -> Unit,
    creationSlot: @Composable (Dp) -> Unit = {},
    settingsSlot: @Composable (bottomOverlayInset: Dp) -> Unit,
) {
    // 悬浮底栏总高：作为页签内容的滚动末端内衬量
    val bottomOverlayInset = homeBottomBarTotalInset +
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
    val glassBackdrop = if (LocalNavBarMode.current == NavBarMode.Glass) {
        rememberLayerBackdrop {
            drawRect(pageBg)
            drawContent()
        }
    } else null
    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = { tabSlide() },
            modifier = Modifier
                .fillMaxSize()
                .then(if (glassBackdrop != null) Modifier.layerBackdrop(glassBackdrop) else Modifier),
            label = "homeTab",
        ) { tab ->
            when (tab) {
                HomeTab.Home -> HomeDashboard(state = uiState, bottomInset = bottomOverlayInset)
                HomeTab.Pets -> petsSlot()
                HomeTab.Creation -> creationSlot(bottomOverlayInset)
                HomeTab.Settings -> settingsSlot(bottomOverlayInset)
            }
        }
        // 悬浮底栏：叠在页签内容之上吸底
        HomeBottomBar(
            selectedTab = selectedTab,
            onHomeClick = { onTabSelect(HomeTab.Home) },
            onPetsClick = { onTabSelect(HomeTab.Pets) },
            onPlusClick = onPlusClick,
            onCreationClick = { onTabSelect(HomeTab.Creation) },
            onSettingsClick = { onTabSelect(HomeTab.Settings) },
            glassBackdrop = glassBackdrop,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

// 页签滑动方向：按枚举序判前进/后退，两页滑满全幅严丝合缝拼接，零重叠零残影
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
            petsSlot = {},
            onTabSelect = {},
            onPlusClick = {},
            settingsSlot = { _ ->
                Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow))
            },
        )
    }
}

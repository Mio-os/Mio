package com.mine.minechat.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.home.HomeUiState
import com.mine.minechat.feature.home.R

// 主页页签私有尺寸（集中声明，ui-rules §3.7）
private val homeTitleGap = 20.dp   // 品牌标题「MineChat」↔ 统计面板

/**
 * 主页页签内容（2026-09-23 由 `HomeScreenContent` 拆出）：品牌标题「MineChat」+ [HomeStatsPanel]。
 *
 * 自 2026-09-23「setting 归 home」起，home 是双页签容器（[com.mine.minechat.feature.home.HomeTab]），
 * 本组件只画**主页那一个页签**的内容——底栏与页签滑动归容器
 * （[com.mine.minechat.feature.home.HomeScreen] 的 `HomeFamilyContent`），本组件零转场/零底栏感知。
 *
 * inset：吃 `statusBarsPadding()`（底栏在容器末位、与状态栏无关）。导航条 inset 由底栏内部
 * `navigationBarsPadding()` 自理，此处不重复消费。
 *
 * 标题**跟主题字体走**（默认字体，不引 Google Fonts），仅放大到 `headlineMedium` + Bold 取「标题感」。
 */
@Composable
internal fun HomeDashboard(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingL),
        verticalArrangement = Arrangement.spacedBy(homeTitleGap),
    ) {
        Text(
            text = stringResource(R.string.home_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        HomeStatsPanel(state = state)
    }
}

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun HomeDashboardPreview() {
    MineChatTheme {
        HomeDashboard(
            state = HomeUiState(
                isLoading = false,
                todayTokens = 1_284_300,
                totalTokens = 8_432_100,
                todayMessages = 23,
                totalMessages = 1_284,
            ),
        )
    }
}
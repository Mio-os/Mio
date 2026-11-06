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
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.home.HomeUiState
import com.mine.minechat.feature.home.R

// 主页页签私有尺寸（集中声明）
private val homeTitleGap = 20.dp   // 品牌标题 ↔ 统计面板

// 主页页签内容：品牌标题「MineChat」+ 统计面板；只画主页页签，底栏与转场归容器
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
            color = MaterialTheme.textColors.primary,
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
package com.mine.minechat.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.home.HomeUiState
import com.mine.minechat.feature.home.R
import com.mine.minechat.feature.home.homeBottomBarTotalInset

// 主页页签内容：顶部品牌标题「MineChat」+ 紧接上方的用量看板
@Composable
internal fun HomeDashboard(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = homeBottomBarTotalInset,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(
                start = Dimens.pageSideInset,
                end = Dimens.pageSideInset,
                top = Dimens.spacingL,
                bottom = bottomInset,
            ),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingL),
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

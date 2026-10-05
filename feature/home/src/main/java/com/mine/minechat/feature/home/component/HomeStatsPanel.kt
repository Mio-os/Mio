package com.mine.minechat.feature.home.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.format.compactNumber
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.home.HomeUiState
import com.mine.minechat.feature.home.R

// 统计面板尺寸（私有集中，ui-rules §3.7；本组件当前无第二消费方，不上提 designsystem）
private val PanelGap = 12.dp          // 大气泡 ↔ 小气泡行
private val PanelCorner = 20.dp       // 气泡圆角（大小气泡同档，统一观感）
private val HeroPadding = 20.dp       // 大气泡内距
private val HeroInnerGap = 4.dp       // 大气泡内纵向间隔
private val HeroUnitGap = 6.dp        // 大数字 ↔ 单位
private val HeroUnitBaseline = 4.dp   // 单位下沉，对齐大数字基线
private val ChipPadding = 16.dp       // 小气泡内距
private val ChipInnerGap = 6.dp       // 小气泡内纵向间隔
private val ChipIconSize = 16.dp
private val ChipIconGap = 6.dp
private val ChipsGap = 12.dp          // 两小气泡之间

/**
 * 主页统计面板：顶部大气泡（今日 token 用量 + 累计）+ 下方两小气泡并排（今日 / 累计消息数）。
 *
 * 配色：**大小气泡同底同色系**（2026-09-24 用户拍板「大气泡颜色跟下面小气泡一致」）——
 * 一律 `surfaceContainerHigh` 素底；标签/次级行/单位 `onSurfaceVariant`，数字 `primary` 强调。
 * （2026-09-22 旧案「大气泡 `primaryContainer` 蓝底 + `onPrimaryContainer` 数字」已废。）
 * 数字口径（token 不过滤分支 / 消息数只算当前分支用户消息）见 `design/功能/主页统计/方案.md` §4。
 */
@Composable
internal fun HomeStatsPanel(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(PanelGap),
    ) {
        HomeTokenHero(state)
        Row(horizontalArrangement = Arrangement.spacedBy(ChipsGap)) {
            HomeStatChip(
                icon = AppIcons.Chat_Send,
                label = stringResource(R.string.home_stats_today_messages),
                value = state.todayMessages,
                isLoading = state.isLoading,
                modifier = Modifier.weight(1f),
            )
            HomeStatChip(
                icon = AppIcons.Chat_Send,
                label = stringResource(R.string.home_stats_total_messages),
                value = state.totalMessages,
                isLoading = state.isLoading,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 大气泡：今日 token 用量为主数字，累计用量为次级行。底/字色与小气泡同档（见 [HomeStatsPanel] KDoc）。 */
@Composable
private fun HomeTokenHero(
    state: HomeUiState,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(PanelCorner),
    ) {
        Column(
            modifier = Modifier.padding(HeroPadding),
            verticalArrangement = Arrangement.spacedBy(HeroInnerGap),
        ) {
            Text(
                text = stringResource(R.string.home_stats_today_usage),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = statNumberText(state.todayTokens, state.isLoading),
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(HeroUnitGap))
                Text(
                    text = stringResource(R.string.home_stats_token_unit),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = HeroUnitBaseline),
                )
            }
            Text(
                text = "${stringResource(R.string.home_stats_total_prefix)} " +
                    statNumberText(state.totalTokens, state.isLoading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 小气泡：图标 + 标签一行，数字为主。 */
@Composable
private fun HomeStatChip(
    icon: ImageVector,
    label: String,
    value: Long,
    isLoading: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(PanelCorner),
    ) {
        Column(
            modifier = Modifier.padding(ChipPadding),
            verticalArrangement = Arrangement.spacedBy(ChipInnerGap),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(ChipIconGap),
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(ChipIconSize),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = statNumberText(value, isLoading),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** 数字位文案：加载中显示占位（不闪假 0），否则走共享 k/m 缩写（`core/designsystem/format`）。 */
@Composable
private fun statNumberText(value: Long, isLoading: Boolean): String =
    if (isLoading) stringResource(R.string.home_stats_placeholder) else value.compactNumber()

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeStatsPanelPreview() {
    MineChatTheme {
        HomeStatsPanel(
            state = HomeUiState(
                isLoading = false,
                todayTokens = 1_284_300,
                totalTokens = 8_432_100,
                todayMessages = 23,
                totalMessages = 1_284,
            ),
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun HomeStatsPanelLoadingPreview() {
    MineChatTheme {
        HomeStatsPanel(state = HomeUiState(), modifier = Modifier.padding(16.dp))
    }
}
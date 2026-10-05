package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R

// 钉死顶栏高度（私有；与 designsystem 折叠顶栏的返回栏 SettingsTopBarHeight 同档 56dp）
private val SettingsTabTopBarHeight = 56.dp

/** 钉死顶栏（2026-09-25 用户拍板：纯标题、无返回箭头、固定不随内容滚）：形态即 SettingsPage
 * 折叠顶栏的「收起态」——56dp 行 + titleLarge 小标题；底色涂页面底色 surfaceContainerLow
 * 挡住上滚内容，状态栏区域由底色盖满（先 background 再 statusBarsPadding，同
 * SettingsCollapsingTopBar 手法）。颜色显式 onSurface——home 页签宿主链无 Surface，
 * LocalContentColor 出厂默认纯黑（同 SettingsUserHeader 名称的教训）。
 * 2026-10-04 D10 拆批自 SettingsScreen.kt 迁入 component（回 Screen 200 行软门内）。 */
@Composable
internal fun SettingsTabTopBar(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .statusBarsPadding()
            .height(SettingsTabTopBarHeight)
            .padding(horizontal = Dimens.pageSideInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsTabTopBarPreview() {
    MineChatTheme {
        SettingsTabTopBar()
    }
}

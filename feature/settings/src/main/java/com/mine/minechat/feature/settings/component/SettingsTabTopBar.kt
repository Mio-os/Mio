package com.mine.minechat.feature.settings.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.RectangleShape
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.settings.R

// 钉死顶栏高度（与折叠顶栏收起态同档 56dp）
private val SettingsTabTopBarHeight = 56.dp

// 钉死顶栏：56dp 行 + titleLarge 小标题，底色盖满状态栏；颜色显式 onSurface（宿主链无 Surface）
@Composable
internal fun SettingsTabTopBar(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .surface(solidStyle(SchemeColorSlot.SurfaceContainerLow), RectangleShape)
            .statusBarsPadding()
            .height(SettingsTabTopBarHeight)
            .padding(horizontal = Dimens.pageSideInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.textColors.primary,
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

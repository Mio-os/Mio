package com.mine.minechat.feature.settings.component

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.component.CardGroup
import com.mine.minechat.core.designsystem.component.CardGroupScope
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.settings.R

/**
 * 设置页「图标条目」统一构建：primary 色左图标 + 标题 + 说明。
 * 六大分区（通用/服务/功能/数据/调试）全部复用（两次法则），在 CardGroup DSL 作用域内以扩展调用；
 * 文案走 @StringRes 在 item 的 Composable 内容 lambda 里解析（CardGroup content 本身非 Composable）。
 */
fun CardGroupScope.settingsEntryItem(
    onClick: () -> Unit,
    icon: ImageVector,
    @StringRes headlineRes: Int,
    @StringRes supportingRes: Int,
) {
    item(
        onClick = onClick,
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(Dimens.iconMedium),
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        headlineContent = { Text(stringResource(headlineRes)) },
        supportingContent = { Text(stringResource(supportingRes)) },
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsEntryItemPreview() {
    MineChatTheme {
        CardGroup(title = { Text("功能调试") }) {
            settingsEntryItem(
                onClick = {},
                icon = AppIcons.Settings_Netcapture,
                headlineRes = R.string.settings_netcapture,
                supportingRes = R.string.settings_netcapture_desc,
            )
            settingsEntryItem(
                onClick = {},
                icon = AppIcons.Settings_Logcat,
                headlineRes = R.string.settings_logcat,
                supportingRes = R.string.settings_logcat_desc,
            )
        }
    }
}

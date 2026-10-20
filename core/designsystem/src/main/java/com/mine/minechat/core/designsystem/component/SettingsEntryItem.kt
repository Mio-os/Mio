package com.mine.minechat.core.designsystem.component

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
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/**
 * 设置页「图标条目」统一构建：primary 色左图标 + 标题 + 说明。
 * 第二个 feature 也要用，故上提 designsystem；文案仍走 @StringRes，在 item 的 Composable 内容 lambda 里解析。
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
                headlineRes = android.R.string.ok,
                supportingRes = android.R.string.cancel,
            )
        }
    }
}
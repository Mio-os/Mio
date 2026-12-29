package com.mine.mio.core.designsystem.component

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
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors

// 设置页「图标条目」统一构建：primary 色左图标 + 标题 + 说明；文案走 @StringRes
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
                tint = MaterialTheme.styleColors.colorScheme.primary,
            )
        },
        headlineContent = { Text(stringResource(headlineRes)) },
        supportingContent = { Text(stringResource(supportingRes)) },
    )
}

@Preview(showBackground = true)
@Composable
private fun SettingsEntryItemPreview() {
    MioTheme {
        val iconPack = LocalMioIconPack.current
        CardGroup(title = { Text("功能调试") }) {
            settingsEntryItem(
                onClick = {},
                icon = iconPack.resolve(MioIconKey.SettingsNetcapture),
                headlineRes = android.R.string.ok,
                supportingRes = android.R.string.cancel,
            )
        }
    }
}
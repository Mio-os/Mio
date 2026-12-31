package com.mine.mio.core.designsystem.component

import androidx.annotation.StringRes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit

// 设置页「图标条目」唯一 A 类门面（视觉排布派发至 StylePack.compositeRenderer.SettingsEntryItem）。
fun CardGroupScope.settingsEntryItem(
    onClick: () -> Unit,
    icon: ImageVector,
    @StringRes headlineRes: Int,
    @StringRes supportingRes: Int,
) {
    item(
        onClick = onClick,
        headlineContent = {
            LocalMioStyleKit.current.compositeRenderer.SettingsEntryItem(
                icon = icon,
                headline = stringResource(headlineRes),
                supporting = stringResource(supportingRes),
                modifier = Modifier,
            )
        },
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

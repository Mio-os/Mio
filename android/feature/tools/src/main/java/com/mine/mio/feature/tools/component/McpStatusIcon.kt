package com.mine.mio.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors

// MCP 图标两态：实心（启用且已连接）/ 描边（否则），着色跟随 primary。
@Composable
internal fun McpStatusIcon(connected: Boolean) {
    val iconPack = LocalMioIconPack.current
    Icon(
        imageVector = iconPack.resolve(
            if (connected) MioIconKey.SettingsMcp else MioIconKey.SettingsMcpOutline,
        ),
        contentDescription = null,
        modifier = Modifier.size(Dimens.iconMedium),
        tint = MaterialTheme.styleColors.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun McpStatusIconPreview() {
    MioTheme {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            McpStatusIcon(connected = true)
            McpStatusIcon(connected = false)
        }
    }
}

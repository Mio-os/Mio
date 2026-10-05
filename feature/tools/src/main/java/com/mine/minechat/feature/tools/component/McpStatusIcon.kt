package com.mine.minechat.feature.tools.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme

/** MCP 图标两态：实心（启用且已连接）/ 描边 0.3dp（否则），着色跟随 primary（同设置页 MCP 图标）。 */
@Composable
internal fun McpStatusIcon(connected: Boolean) {
    Icon(
        imageVector = if (connected) AppIcons.Settings_Mcp else AppIcons.Settings_Mcp_Outline,
        contentDescription = null,
        modifier = Modifier.size(Dimens.iconMedium),
        tint = MaterialTheme.colorScheme.primary,
    )
}

@Preview(showBackground = true)
@Composable
private fun McpStatusIconPreview() {
    MineChatTheme {
        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM)) {
            McpStatusIcon(connected = true)
            McpStatusIcon(connected = false)
        }
    }
}

package com.mine.minechat.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.feature.chat.R

private val compressRowPadding = 12.dp
private val compressRowIconSize = 18.dp
private val compressRowGap = 10.dp

// 导航与执行是兄弟点击区，执行按钮不会冒泡到配置入口；未配模型时保留配置入口。
@Composable
internal fun ConfigBoxCompressRow(config: SessionConfig?, onConfigure: () -> Unit, onCompress: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).clickable(onClick = onConfigure).padding(compressRowPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(AppIcons.Settings_ContextCompress, null, Modifier.size(compressRowIconSize))
            Column(Modifier.weight(1f).padding(start = compressRowGap)) {
                Text(stringResource(R.string.chat_config_compress), style = MaterialTheme.typography.bodyLarge)
                Text(compressSummary(config), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(AppIcons.Chevron_Right, null, Modifier.size(compressRowIconSize))
        }
        TextButton(
            onClick = onCompress,
            enabled = config?.compressModelId?.isNotBlank() == true,
            modifier = Modifier.padding(end = compressRowPadding),
        ) { Text(stringResource(R.string.chat_config_compress_now)) }
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ConfigBoxCompressRowPreview() {
    MineChatTheme { ConfigBoxCompressRow(SessionConfig(compressModelId = "model"), {}, {}) }
}

package com.mine.mio.feature.chat.composer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.icon.LocalMioIconPack
import com.mine.mio.core.designsystem.icon.MioIconKey
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.feature.chat.R

private val CompressButtonMinDim = 1.dp

private val compressRowStartPadding = 12.dp
private val compressRowVerticalPadding = 12.dp
private val compressRowIconSize = 18.dp
private val compressRowGap = 10.dp
private val compressActionEndPadding = 4.dp
private val compressActionInnerHorizontal = 8.dp
private val compressActionInnerVertical = 4.dp

// 外部「上下文压缩」快捷行：左侧进入压缩参数页，右侧「立即压缩」恒展示且右缘与上方菜单行齐平；
// 未单独绑定压缩模型时默认复用当前聊天模型，不再置灰禁用。
@Composable
internal fun ConfigBoxCompressRow(config: SessionConfig?, onConfigure: () -> Unit, onCompress: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .clickable(onClick = onConfigure)
                .padding(start = compressRowStartPadding, top = compressRowVerticalPadding, bottom = compressRowVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = LocalMioIconPack.current.resolve(MioIconKey.ContextCompress),
                contentDescription = null,
                tint = MaterialTheme.styleColors.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(compressRowIconSize),
            )
            Text(
                text = stringResource(R.string.chat_config_compress),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = compressRowGap),
            )
        }
        MioTextButton(
            onClick = onCompress,
            contentPadding = PaddingValues(
                horizontal = compressActionInnerHorizontal,
                vertical = compressActionInnerVertical,
            ),
            modifier = Modifier
                .defaultMinSize(minWidth = CompressButtonMinDim, minHeight = CompressButtonMinDim)
                .padding(end = compressActionEndPadding),
        ) {
            Text(
                text = stringResource(R.string.chat_config_compress_now),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 240)
@Composable
private fun ConfigBoxCompressRowPreview() {
    MioTheme { ConfigBoxCompressRow(SessionConfig(), {}, {}) }
}

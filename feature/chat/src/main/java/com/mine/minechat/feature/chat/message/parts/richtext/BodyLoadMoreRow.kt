package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.R
import com.mine.minechat.feature.chat.message.LocalReadPositions

// 预取提前量：续加载行进入「视口下方一屏半」内即自动铺下一批。
private const val BodyPrefetchScreens = 1.5f

// 正文由用户点击续页，工具长输出可启用自动续页。
@Composable
internal fun BodyLoadMoreRow(
    remainingBlocks: Int,
    autoPrefetch: Boolean = false,
    earlier: Boolean = false,
    onLoad: () -> Unit,
) {
    val reading = LocalReadPositions.current
    val prefetchModifier = if (autoPrefetch) {
        val viewHeight = LocalView.current.height
        var prefetched by remember(remainingBlocks) { mutableStateOf(false) }
        var lastMotion by remember { mutableStateOf(0L) }
        Modifier.onGloballyPositioned { coords ->
            val direction = if (earlier) 1 else -1
            val intent = reading == null || reading.direction == direction && reading.motion != lastMotion
            val top = coords.positionInWindow().y
            val close = if (earlier) top > -viewHeight / 2f else top + coords.size.height < viewHeight * BodyPrefetchScreens
            if (!prefetched && viewHeight > 0 && intent && close) {
                lastMotion = reading?.motion ?: 0L
                prefetched = true
                onLoad()
            }
        }
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(prefetchModifier)
            .clickable { onLoad() }
            .padding(vertical = Dimens.spacingS),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_body_load_more, remainingBlocks),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
        )
    }
}

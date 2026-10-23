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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.feature.chat.R

/** 预取提前量：续加载行进入「视口下方一屏半」内即自动铺下一批（与抓包树同款纪律）。 */
private const val BodyPrefetchScreens = 1.5f

/**
 * 单条正文的「继续加载」行（超 [BodyPagingEnableChars] 才出现）：点击 = 手动铺下一批；
 * 进入视口下方一屏半内 = 自动铺（只追加、不重建，锚定纪律同消息分页）。
 *
 * 常态消息（≤2 万字）根本不会组合到这一行 ⇒ 零行为变化。
 */
@Composable
internal fun BodyLoadMoreRow(remainingBlocks: Int, onLoad: () -> Unit) {
    val viewHeight = LocalView.current.height
    // remaining 变化 = 已铺新一批 ⇒ 重置预取闸（否则铺完第一批后永久不再自动预取）
    var prefetched by remember(remainingBlocks) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                if (!prefetched && viewHeight > 0 &&
                    coords.boundsInWindow().bottom < viewHeight * BodyPrefetchScreens
                ) {
                    prefetched = true
                    onLoad()
                }
            }
            .clickable { onLoad() }
            .padding(vertical = Dimens.spacingS),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_body_load_more, remainingBlocks),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

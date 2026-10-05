package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.R

// 浮条尺寸（私有集中于此；公共尺寸见 core/designsystem/theme/Dimens.kt）
private val chipSpinnerSize = 16.dp
private val chipCorner = 24.dp
private val chipElevation = 3.dp

/**
 * 「正在加载更早的消息」浮条（2026-09-27 阶段 5 分页）：叠在列表顶部、顶栏之下的一枚胶囊，
 * 只在 [ChatUiState]`.loadingOlder`（读回全链、拼接更早一页期间）出现。
 *
 * ⚠ **为什么是 overlay 而不是列表项**：往 `LazyColumn` 加 item（哪怕只加一个加载行）会**整体平移 item 下标**，
 * 而位置记忆（[SavedScroll] 是 index+offset 位置式）与顶部预取阈值都吃下标 ⇒ 一次拼接就把用户记下的位置
 * 与阈值判据全挪位。浮条不进列表 ⇒ 下标语义零变化（[MessageList] 的 `scroll-bottom` 锚点同理，故也不动它）。
 *
 * 显隐用 [AnimatedVisibility] 淡入淡出：拼接本身很快（一次整树读），硬切会闪一下。
 * 转圈复用 material3 [ContainedLoadingIndicator]（同 [GeneratingIndicator] 的用法：去掉背景圆只留弧）。
 */
@Composable
internal fun LoadOlderChip(visible: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(chipCorner),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            tonalElevation = chipElevation,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS),
                modifier = Modifier.padding(horizontal = Dimens.spacingM, vertical = Dimens.spacingS),
            ) {
                ContainedLoadingIndicator(
                    modifier = Modifier.size(chipSpinnerSize),
                    containerColor = Color.Transparent,
                    indicatorColor = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.chat_loading_older),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LoadOlderChipPreview() {
    MineChatTheme {
        LoadOlderChip(visible = true)
    }
}
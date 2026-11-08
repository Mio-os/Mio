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
import com.mine.minechat.core.designsystem.theme.style.SchemeColorSlot
import com.mine.minechat.core.designsystem.theme.style.solidStyle
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.feature.chat.ChatUiState
import com.mine.minechat.feature.chat.R

// 浮条尺寸（私有集中于此；公共尺寸见 core/designsystem/theme/Dimens.kt）
private val chipSpinnerSize = 16.dp
private val chipCorner = 24.dp
private val chipElevation = 3.dp

// 「正在加载更早的消息」浮条：叠在列表顶部的胶囊，loadingOlder 期间出现。
// 用 overlay 而非列表项，避免往 LazyColumn 加 item 平移下标、破坏位置记忆与预取阈值。
@Composable
internal fun LoadOlderChip(visible: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut(), modifier = modifier) {
        // 填充归 surface 收口（surfaceVariant@0.92）；tonalElevation 对显式色本就无效，原样保留
        Surface(
            shape = RoundedCornerShape(chipCorner),
            color = Color.Transparent,
            modifier = Modifier.surface(solidStyle(SchemeColorSlot.SurfaceVariant, 0.92f), RoundedCornerShape(chipCorner)),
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
package com.mine.minechat.feature.chat.message

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.icon.AppIcons
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.R

// FAB 尺寸：40dp 圆（M3 small FAB 档）/ 图标 24dp / 抬升 4dp
private val jumpFabSize = 40.dp
private val jumpFabElevation = 4.dp

// 半透明度对齐 MR MessageJumper 配色（§7.8 配色参考）：surfaceColorAtElevation(4dp) × 65%，悬浮于列表内容之上
private const val JUMP_FAB_ALPHA = 0.65f

/**
 * 「回到底部」悬浮 FAB：离底时淡入 + 缩放浮现，回底后淡出；点击执行 [onClick]
 * （上层 [MessageList] 接 [ScrollDirector.jumpToBottom]：显式回底指令 = 恢复跟随 + 收敛落底）。
 */
@Composable
internal fun JumpToBottomFab(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.6f),
        exit = fadeOut() + scaleOut(targetScale = 0.6f),
    ) {
        Surface(
            onClick = onClick,
            modifier = Modifier.size(jumpFabSize),
            shape = CircleShape,
            color = MaterialTheme.colorScheme
                .surfaceColorAtElevation(jumpFabElevation)
                .copy(alpha = JUMP_FAB_ALPHA),
            tonalElevation = jumpFabElevation,
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = AppIcons.Chat_ScrollToBottom,
                    contentDescription = stringResource(R.string.chat_scroll_to_bottom),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(Dimens.iconMedium),
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun JumpToBottomFabPreview() {
    MineChatTheme {
        JumpToBottomFab(visible = true, onClick = {})
    }
}

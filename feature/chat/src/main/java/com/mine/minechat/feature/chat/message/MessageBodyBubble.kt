package com.mine.minechat.feature.chat.message

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.style.surface
import com.mine.minechat.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.minechat.core.designsystem.theme.style.SurfaceSlot
import com.mine.minechat.feature.chat.message.parts.TextPart
import com.mine.minechat.feature.chat.message.parts.respectMessageSurface
import dev.chrisbanes.haze.HazeState

// 用户消息正文容器（primaryContainer 气泡样式）；气泡关闭时透明。
// 助手正文容器已随旧渲染路径退役（2026-11-09）——助手正文直排气泡内，见 BubbleParts。
@Composable
internal fun UserBodyBubble(content: String, config: MessageDisplayConfig, modifier: Modifier = Modifier) {
    val haze = config.hazeState
    val style = LocalSurfaceEngine.current.surface(SurfaceSlot.UserBubble, haze).respectMessageSurface()
    val shape = MaterialTheme.shapes.large
    Surface(
        shape = shape,
        // 填充/描边全由 Modifier.surface 收口，Surface 只做壳
        color = Color.Transparent,
        // 显式 contentColor：透明壳时 contentColorFor 推导不出 onPrimaryContainer，正文会变黑
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        modifier = modifier.surface(style, shape, haze),
    ) {
        Column(modifier = Modifier.padding(Dimens.spacingM)) {
            TextPart(
                content,
                modifier = Modifier.animateContentSize(),
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
            )
        }
    }
}

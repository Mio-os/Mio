package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.surface
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.feature.chat.message.parts.TextPart
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.respectMessageSurface

// 用户消息正文容器（primaryContainer 气泡样式）；气泡关闭时透明。
// 助手正文容器已随旧渲染路径退役（2026-11-09）——助手正文直排气泡内，见 BubbleParts。
@Composable
internal fun UserBodyBubble(
    content: String,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
    preparedArtifact: MarkdownArtifact? = null,
) {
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
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
                paginate = false,
                preparedArtifact = preparedArtifact,
            )
        }
    }
}

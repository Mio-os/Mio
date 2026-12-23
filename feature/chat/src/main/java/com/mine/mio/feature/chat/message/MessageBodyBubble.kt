package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.mine.mio.core.contentui.render.LocalContentViewport
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.respectMessageSurface
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.core.designsystem.theme.style.ViewportClampedGlassSurface
import com.mine.mio.feature.chat.message.parts.TextPart

// 用户消息正文容器（primaryContainer 气泡样式，对齐桌面端右上角 6dp 准直角与 Mio CardGroup 组合圆角）；
// 复用 ViewportClampedGlassSurface 同步享受静态预模糊玻璃免每帧模糊。
@Composable
internal fun UserBodyBubble(
    content: String,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
    bubblePosition: BubbleGroupPosition = BubbleGroupPosition.Solo,
    preparedArtifact: MarkdownArtifact? = null,
) {
    val haze = config.hazeState
    val engine = LocalSurfaceEngine.current
    val style = engine.surface(SurfaceSlot.UserBubble, haze).respectMessageSurface()
    val shapes = LocalMioStyleKit.current.shapes
    val shape = chatBubbleShape(
        isUser = true,
        position = bubblePosition,
        outerCorner = shapes.groupOuterCorner,
        innerCorner = shapes.groupInnerCorner,
        tailCorner = shapes.bubbleTailCorner,
    )
    val viewport = LocalContentViewport.current
    val viewportBounds = remember(viewport) { viewport?.let { vp -> { vp.boundsInWindow() } } }
    ViewportClampedGlassSurface(
        style = style,
        shape = shape,
        hazeState = haze,
        contentColor = engine.userBubbleContentColor(),
        viewportBounds = viewportBounds,
        modifier = modifier,
    ) {
        Column(modifier = Modifier.padding(Dimens.spacingM)) {
            TextPart(
                content,
                hazeState = config.hazeState,
                markdownEnabled = config.markdownEnabled,
                latexEnabled = config.latexEnabled,
                htmlEnabled = config.htmlEnabled,
                preparedArtifact = preparedArtifact,
            )
        }
    }
}

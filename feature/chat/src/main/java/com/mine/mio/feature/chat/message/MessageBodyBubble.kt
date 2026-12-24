package com.mine.mio.feature.chat.message

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.mine.mio.core.contentui.render.LocalMarkdownContentColors
import com.mine.mio.core.contentui.render.LocalMessageSurfaceVisible
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.contentui.render.onPrimaryMarkdownContentColors
import com.mine.mio.core.contentui.render.respectMessageSurface
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.GlassSurface
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.style.SurfaceSlot
import com.mine.mio.feature.chat.message.parts.TextPart

// 用户消息正文容器（支持容器底 / 母板底 / 强调色实底三态：强调色实底上同步切换高对比链接/行内代码/引用/选区色板）；
// 复用 GlassSurface 同步享受静态预模糊玻璃免每帧模糊。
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
    val surfaceVisible = LocalMessageSurfaceVisible.current
    val usesPrimaryFill = surfaceVisible && engine.userBubbleUsesPrimaryFill
    val style = engine.surface(SurfaceSlot.UserBubble, haze).respectMessageSurface()
    val shapes = LocalMioStyleKit.current.shapes
    val shape = chatBubbleShape(
        isUser = true,
        position = bubblePosition,
        outerCorner = shapes.groupOuterCorner,
        innerCorner = shapes.groupInnerCorner,
        tailCorner = shapes.bubbleTailCorner,
        cornerCurve = shapes.cornerCurve,
    )
    val colorScheme = MaterialTheme.colorScheme
    val contentColors = remember(colorScheme, usesPrimaryFill) {
        if (usesPrimaryFill) onPrimaryMarkdownContentColors(colorScheme) else null
    }
    val selectionColors = engine.userBubbleTextSelectionColors(surfaceVisible = surfaceVisible)
    GlassSurface(
        style = style,
        shape = shape,
        hazeState = haze,
        contentColor = engine.userBubbleContentColor(surfaceVisible = surfaceVisible),
        isolateBackdropLayer = true,
        modifier = modifier,
    ) {
        CompositionLocalProvider(
            LocalMarkdownContentColors provides contentColors,
            LocalTextSelectionColors provides selectionColors,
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
}

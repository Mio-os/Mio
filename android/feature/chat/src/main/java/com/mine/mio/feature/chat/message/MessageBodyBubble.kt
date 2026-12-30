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
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.style.LocalMioStyleKit
import com.mine.mio.core.designsystem.theme.style.LocalSurfaceEngine
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.feature.chat.message.parts.TextPart

// 用户消息正文容器（支持容器底 / 母板底 / 强调色实底三态与文档流无气泡形态）：
// 表面壳体 100% 委派给当前 StylePack.chatStageRenderer.MessageFrame，同步保留高对比内容色与嵌套玻璃降级护栏。
@Composable
internal fun UserBodyBubble(
    content: String,
    config: MessageDisplayConfig,
    modifier: Modifier = Modifier,
    bubblePosition: BubbleGroupPosition = BubbleGroupPosition.Solo,
    preparedArtifact: MarkdownArtifact? = null,
) {
    val haze = config.hazeState
    val kit = LocalMioStyleKit.current
    val engine = LocalSurfaceEngine.current
    val inheritedVisible = LocalMessageSurfaceVisible.current
    val surfaceVisible = inheritedVisible && effectiveMessageSurfaceVisible(config)
    val innerContentSurfaceVisible = inheritedVisible && effectiveInnerContentSurfaceVisible(config)
    val usesPrimaryFill = surfaceVisible && engine.userBubbleUsesPrimaryFill
    val shape = chatBubbleShapeForPack(
        tokens = kit.tokens,
        isUser = true,
        position = bubblePosition,
    )
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val contentColors = remember(colorScheme, usesPrimaryFill) {
        if (usesPrimaryFill) onPrimaryMarkdownContentColors(colorScheme) else null
    }
    val selectionColors = engine.userBubbleTextSelectionColors(surfaceVisible = surfaceVisible)
    kit.chatStageRenderer.MessageFrame(
        isUser = true,
        openTop = false,
        openBottom = false,
        isSliced = false,
        surfaceVisible = surfaceVisible,
        hazeState = haze,
        shape = shape,
        modifier = modifier,
    ) {
        CompositionLocalProvider(
            LocalMessageSurfaceVisible provides innerContentSurfaceVisible,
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

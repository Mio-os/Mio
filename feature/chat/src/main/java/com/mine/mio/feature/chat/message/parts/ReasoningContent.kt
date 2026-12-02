package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.messageVerticalScroll
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import com.mine.mio.feature.chat.message.trackListTouch
import dev.chrisbanes.haze.HazeState

// 思考正文（与正文同构的增量 Markdown 渲染）：正文支持的所有 Markdown/图片/代码块/公式能力思考区全部原生拥有；
// 预览态保留底部渐变淡出 + 限高 100dp + 可滚动。
@Composable
internal fun ReasoningContent(
    content: String,
    isPreview: Boolean,
    scrollState: ScrollState,
    touchFlag: ListTouchFlag,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    hazeState: HazeState? = config.hazeState,
    fadeHeight: Float = 64f,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .let { contentModifier ->
                if (isPreview) {
                    contentModifier
                        .drawWithCache {
                            val layerPaint = Paint()
                            val stop = if (size.height > 0f) {
                                (fadeHeight / size.height).coerceIn(0f, 0.5f)
                            } else {
                                0f
                            }
                            val brush = if (stop > 0f) {
                                Brush.verticalGradient(
                                    startY = 0f,
                                    endY = size.height,
                                    colorStops = arrayOf(
                                        0.0f to Color.Transparent,
                                        stop to Color.Black,
                                        (1f - stop) to Color.Black,
                                        1f to Color.Transparent,
                                    ),
                                )
                            } else {
                                null
                            }
                            onDrawWithContent {
                                if (brush == null) {
                                    drawContent()
                                    return@onDrawWithContent
                                }
                                val canvas = drawContext.canvas
                                canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
                                try {
                                    drawContent()
                                    drawRect(brush = brush, size = size, blendMode = BlendMode.DstIn)
                                } finally {
                                    canvas.restore()
                                }
                            }
                        }
                        .heightIn(max = 100.dp)
                        .trackListTouch(touchFlag)
                        .messageVerticalScroll(scrollState)
                } else {
                    contentModifier
                }
            },
    ) {
        MarkdownText(
            content = content.trimEnd(),
            color = MaterialTheme.textColors.secondary,
            style = MaterialTheme.typography.bodySmall,
            hazeState = hazeState,
            markdownEnabled = config.markdownEnabled,
            latexEnabled = config.latexEnabled,
            htmlEnabled = config.htmlEnabled,
            paginate = false,
        )
    }
}

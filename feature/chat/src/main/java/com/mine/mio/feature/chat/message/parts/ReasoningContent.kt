package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import com.mine.mio.feature.chat.message.LocalCanonicalSelectionDocument
import com.mine.mio.feature.chat.message.LocalDocumentReadPositions
import com.mine.mio.feature.chat.message.document.PartKey
import com.mine.mio.feature.chat.message.parts.richtext.DocumentReasoningContent
import com.mine.mio.feature.chat.message.ListTouchFlag
import com.mine.mio.feature.chat.message.messageVerticalScroll
import com.mine.mio.feature.chat.message.streamContentSize
import com.mine.mio.feature.chat.message.trackListTouch

// 思考正文：预览态底部渐变淡出 + 限高 100dp + 可滚动；预览态额外挂 trackListTouch，
// 供 ReasoningPreviewTailPin 的「按下即冻结」电平使用
@Composable
internal fun ReasoningContent(
    content: String,
    isPreview: Boolean,
    scrollState: ScrollState,
    touchFlag: ListTouchFlag,
    fadeHeight: Float = 64f,
) {
    if (LocalDocumentReadPositions.current != null) {
        val source = LocalCanonicalSelectionDocument.current?.takeIf {
            it.document.id.partKey is PartKey.Thinking && it.document.s1Source == content
        }
        ReportExpansionReady(identity = content, ready = source != null)
        if (source != null) DocumentReasoningContent(source, isPreview)
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 增长平滑住在思考卡的圆角内，显隐仍由 ThinkingStepRow 管。
            // ⚠ 不可外移：本列在思考卡圆角 Surface 内侧，上提会让圆角贴不到动画中的底边
            .streamContentSize(content)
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
        ReasoningText(content)
    }
}

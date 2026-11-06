package com.mine.minechat.feature.chat.message.parts

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.designsystem.theme.textColors
import com.mine.minechat.feature.chat.message.ListTouchFlag
import com.mine.minechat.feature.chat.message.trackListTouch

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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            // 增长平滑：animateContentSize 抹平流式每 delta 的高度硬台阶（显隐动画归 ThinkingStepRow 管）
            // ⚠ 不可外移：本列在思考卡圆角 Surface 内侧，上提会让圆角贴不到动画中的底边
            .animateContentSize()
            .let { contentModifier ->
                if (isPreview) {
                    contentModifier
                        .graphicsLayer { alpha = 0.99f }
                        .drawWithCache {
                            val brush = Brush.verticalGradient(
                                startY = 0f,
                                endY = size.height,
                                colorStops = arrayOf(
                                    0.0f to Color.Transparent,
                                    (fadeHeight / size.height) to Color.Black,
                                    (1f - fadeHeight / size.height) to Color.Black,
                                    1f to Color.Transparent,
                                ),
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(brush = brush, size = size, blendMode = BlendMode.DstIn)
                            }
                        }
                        .heightIn(max = 100.dp)
                        .trackListTouch(touchFlag)
                        .verticalScroll(scrollState)
                } else {
                    contentModifier
                }
            },
    ) {
        Text(
            // 结构性尾空白 = 排版噪音，渲染侧 trimEnd；库里 content 原样不动（回传/导出保真）
            text = content.trimEnd(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.textColors.secondary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

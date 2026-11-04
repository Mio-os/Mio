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
import com.mine.minechat.feature.chat.message.ListTouchFlag
import com.mine.minechat.feature.chat.message.trackListTouch

/**
 * 思考正文：预览态底部渐变淡出 + 限高 100dp + 可滚动（正文仍纯文本直出）。
 * 2026-11-04 自 ReasoningStep.kt 拆出（守 300 硬门）；预览态额外挂 `trackListTouch`，
 * 供 [ReasoningPreviewTailPin] 的「按下即冻结」电平使用。
 */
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
            // 增长平滑：展开态流式每 delta 高度硬台阶 +1 行 ⇒ 钉底逐行硬跳 =
            // 「下面一直闪」；弹簧抹平后与正文观感一致。显隐动画仍归 ThinkingStepRow 的
            // AnimatedVisibility（裁剪驱动）管——本层只接管稳态增长，不回到甲案前「整卡动画 + 裸 if」。
            //
            // ⚠ 位置不可外移：本列在思考卡圆角 Surface 的**内侧**，动画在此时
            // Surface 按**动画中的高度**测量、圆角贴着底边走；一旦上提到卡外或「思考+正文」共同父容器，
            // Surface 仍按**终值**测量，底边圆角落在父高度之外被裁掉 ⇒ 屏上反复「直角切口 ↔ 圆角」。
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
            // #40 HTML 空白语义：结构性尾空白=排版噪音，渲染侧收 trimEnd（回补
            // #17 的「Gemini 尾部 \n\n 展开多两空行」治理；#39 原样纪元曾拆）。库里 content 原样不动（回传/导出保真）。
            text = content.trimEnd(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

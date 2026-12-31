package com.mine.mio.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

// 超宽单行文本的边缘渐隐宽度（仅在可继续横滑的一侧显示）
private val ScrollableTextEdgeFadeWidth = 18.dp
private val PreviewWidth = 180.dp

// 单行可横滑文本（公共）：内容未超宽时静止且零离屏开销；超宽时支持左右滑动查看全名/后缀/路径，
// 并在可滚动侧叠加透明边缘渐隐提示（DstIn 遮罩，适配纯色/颗粒/玻璃任意背景）。
@Composable
fun ScrollableSingleLineText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    contentAlignment: Alignment = Alignment.CenterStart,
    edgeFadeWidth: Dp = ScrollableTextEdgeFadeWidth,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(text) {
        if (scrollState.value != 0) scrollState.scrollTo(0)
    }
    Box(
        modifier = modifier.horizontalEdgeFade(
            scrollState = scrollState,
            edgeFadeWidth = edgeFadeWidth,
        ),
        contentAlignment = contentAlignment,
    ) {
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.horizontalScroll(scrollState),
        )
    }
}

// 视口边缘渐隐遮罩：挂载在外层 Box 上保持贴边不动，不随内层文字一起滚动；
// 显式 saveLayer 隔离文字与背景，避免 RenderNode Offscreen 扁平化后 DstIn 捅穿底色发黑。
private fun Modifier.horizontalEdgeFade(
    scrollState: ScrollState,
    edgeFadeWidth: Dp,
): Modifier = if (edgeFadeWidth <= 0.dp) {
    this
} else {
    drawWithCache {
        val layerPaint = Paint()
        val fadePx = minOf(edgeFadeWidth.toPx(), size.width / 3f)
        val leftBrush = if (fadePx > 0f) {
            Brush.horizontalGradient(
                colors = listOf(Color.Transparent, Color.Black), // optical-color: offscreen BlendMode.DstIn alpha edge-fade mask
                startX = 0f,
                endX = fadePx,
            )
        } else {
            null
        }
        val rightBrush = if (fadePx > 0f) {
            Brush.horizontalGradient(
                colors = listOf(Color.Black, Color.Transparent), // optical-color: offscreen BlendMode.DstIn alpha edge-fade mask
                startX = size.width - fadePx,
                endX = size.width,
            )
        } else {
            null
        }
        onDrawWithContent {
            val overflowed = scrollState.maxValue in 1 until Int.MAX_VALUE
            val fadeLeft = overflowed && scrollState.canScrollBackward && leftBrush != null
            val fadeRight = overflowed && scrollState.canScrollForward && rightBrush != null
            if (!fadeLeft && !fadeRight) {
                drawContent()
                return@onDrawWithContent
            }
            val canvas = drawContext.canvas
            canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
            try {
                drawContent()
                if (fadeLeft) {
                    drawRect(
                        brush = leftBrush,
                        topLeft = Offset.Zero,
                        size = Size(fadePx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
                if (fadeRight) {
                    drawRect(
                        brush = rightBrush,
                        topLeft = Offset(size.width - fadePx, 0f),
                        size = Size(fadePx, size.height),
                        blendMode = BlendMode.DstIn,
                    )
                }
            } finally {
                canvas.restore()
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ScrollableSingleLineTextPreview() {
    MioTheme {
        Column(
            modifier = Modifier.padding(MaterialTheme.mioSpacing.l),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.s),
        ) {
            ScrollableSingleLineText(
                text = "gpt-4o",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.width(PreviewWidth),
            )
            ScrollableSingleLineText(
                text = "gemini-2.5-pro-preview-05-06-thinking-fast",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.width(PreviewWidth),
            )
        }
    }
}

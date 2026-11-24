package com.mine.mio.feature.browser

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import kotlin.math.roundToInt

// 固定逻辑视口测量一次内层整窗（顶栏 + WebView + 底栏），外层只通过 graphicsLayer 等比缩放；
// 拖大拖小时网页与按钮同比例缩放、绝不重新排版；最小化时保活挂载但上报 0×0 占位不挡底层聊天。
@Composable
internal fun BrowserScaledLayout(
    viewport: BrowserWindowSize,
    scale: Float,
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val visibility = if (visible) Modifier else Modifier.clearAndSetSemantics { }
    val layer = if (visible) Modifier else Modifier.graphicsLayer {
        alpha = 0f
        clip = true
    }
    Layout(content = content, modifier = modifier.then(visibility).then(layer)) { measurables, _ ->
        val vw = viewport.width.roundToInt().coerceAtLeast(1)
        val vh = viewport.height.roundToInt().coerceAtLeast(1)
        val child = measurables.single().measure(Constraints.fixed(vw, vh))
        val width = if (visible) (child.width * scale).roundToInt().coerceAtLeast(1) else 0
        val height = if (visible) (child.height * scale).roundToInt().coerceAtLeast(1) else 0
        layout(width, height) {
            if (visible) {
                child.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale
                    scaleY = scale
                }
            } else {
                child.place(0, 0)
            }
        }
    }
}

package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import com.mine.minechat.core.renderengine.latex.LatexFormula

// 公式渲染（块级原语）：委托 core:renderengine 公式适配层；颜色默认取气泡正文色，尺寸随 fontSize 缩放。
// 非法 latex 以错误色可见渲染；行内路径的失败降级见 MarkdownMath.appendMathInline。
@Composable
fun MathText(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    fontSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
) {
    LatexFormula(latex = latex, modifier = modifier, fontSize = fontSize, color = color)
}

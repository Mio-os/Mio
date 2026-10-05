package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import com.mine.minechat.core.renderengine.latex.LatexFormula

/**
 * 公式渲染（块级原语）：委托 core:renderengine 公式适配层（huarangmeng/latex 引擎）。
 * 颜色取 [color]（默认气泡正文色 LocalContentColor），尺寸随 [fontSize] 缩放。
 * 非法 latex 不再静默吞：引擎对未识别命令以错误色渲染（可见失败）；
 * 行内路径的失败降级见 MarkdownMath.appendMathInline（null → 字面量文本）。
 */
@Composable
fun MathText(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    fontSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
) {
    LatexFormula(latex = latex, modifier = modifier, fontSize = fontSize, color = color)
}

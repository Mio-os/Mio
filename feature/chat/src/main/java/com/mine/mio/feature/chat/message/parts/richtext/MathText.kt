package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.TextUnit
import com.mine.mio.core.renderengine.latex.LatexFormula
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.feature.chat.message.document.blockFormulaSelectionText
import com.mine.mio.feature.chat.message.inlineSelectionText

// 公式渲染（块级原语）：委托 core:renderengine 公式适配层；颜色默认取气泡正文色，尺寸随 fontSize 缩放。
// 非法 latex 保留原式字面文本；行内路径由 DocumentInlineRenderer 使用同一测量器。
@Composable
fun MathText(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    fontSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
) {
    val measurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val size = measurer.blockSize(latex, fontSize, color)?.takeIf { it.width > 0 && it.height > 0 }
    val canonical = blockFormulaSelectionText(latex)
    val text = remember(canonical, size) {
        buildAnnotatedString {
            if (size == null) append(canonical) else appendInlineContent("block-formula", canonical)
        }
    }
    val selection = inlineSelectionText(text)
    val density = LocalDensity.current
    val content = if (size == null) emptyMap() else mapOf(
        "block-formula" to InlineTextContent(Placeholder(
            width = with(density) { size.width.toSp() },
            height = with(density) { size.height.toSp() },
            placeholderVerticalAlign = PlaceholderVerticalAlign.Top,
        )) {
            DisableSelection { LatexFormula(latex, fontSize = fontSize, color = color) }
        },
    )
    Text(
        text = selection?.text ?: text,
        inlineContent = content,
        style = TextStyle(fontSize = fontSize),
        color = color,
        modifier = modifier.then(selection?.modifier ?: Modifier),
        onTextLayout = selection?.onTextLayout ?: {},
    )
}

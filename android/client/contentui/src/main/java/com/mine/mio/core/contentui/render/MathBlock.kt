package com.mine.mio.core.contentui.render

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.selection.inlineSelectionText

// 块公式内边距
private val MathBlockPadding = 8.dp

// 块公式（$$…$$）：居中 + 横向滚动 + 8dp 内边距，超宽公式横向滑动不撑破气泡；透明 BasicText 承接原生选区复制。
@Composable
fun MathBlock(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    fontSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
) {
    val selectionText = "\$\$$latex\$\$"
    val selection = inlineSelectionText(selectionText)
    Box(modifier = modifier.padding(MathBlockPadding)) {
        BasicText(
            text = selection?.text ?: AnnotatedString(selectionText),
            style = TextStyle(color = Color.Transparent, fontSize = fontSize),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            modifier = Modifier.matchParentSize().then(selection?.modifier ?: Modifier),
            onTextLayout = selection?.onTextLayout ?: {},
        )
        MathText(
            latex = latex,
            color = color,
            fontSize = fontSize,
            modifier = Modifier
                .align(Alignment.Center)
                .horizontalScroll(rememberScrollState()),
        )
    }
}

package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp

// 块公式内边距（对齐 MR MathBlock）
private val MathBlockPadding = 8.dp

/**
 * 块公式（$$…$$）：居中 + 横向滚动 + 8dp 内边距（对齐 MR MathBlock）。
 * 超宽公式（长矩阵/连等式）横向滑动，不撑破气泡。
 */
@Composable
fun MathBlock(
    latex: String,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    fontSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
) {
    Box(modifier = modifier.padding(MathBlockPadding)) {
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
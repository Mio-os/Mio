package com.mine.mio.core.contentui.render

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import dev.chrisbanes.haze.HazeState
import com.mine.mio.core.designsystem.theme.mioSpacing

// 原生 HTML 块容器（div/section/… 及含块级子元素的自定义标签）：直接消费 DocumentBlock.StyledContainer。
@Composable
fun HtmlBlockContainer(
    block: DocumentBlock.StyledContainer,
    hazeState: HazeState?,
    htmlEnabled: Boolean = true,
) {
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val contentColors = rememberMarkdownContentColors()
    val codeFontFamily = MaterialTheme.mioCodeFontFamily
    val inheritedStyle = if (htmlEnabled && block.style != null && !block.style.isEmpty) {
        block.style.toComposeSpanStyle(colorScheme, contentColors.surfaceLuminance, codeFontFamily)
    } else null
    val content: @Composable () -> Unit = {
        val align = if (htmlEnabled) block.textAlign else null
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m)) {
            ForEachKeyedBlock(block.children) { child ->
                val alignedChild = if (align != null && child is DocumentBlock.Paragraph && child.textAlign == null) {
                    child.copy(textAlign = align)
                } else {
                    child
                }
                MarkdownDocumentBlock(alignedChild, hazeState, htmlEnabled)
            }
        }
    }
    if (inheritedStyle != null) {
        ProvideTextStyle(LocalTextStyle.current.merge(inheritedStyle), content)
    } else {
        content()
    }
}

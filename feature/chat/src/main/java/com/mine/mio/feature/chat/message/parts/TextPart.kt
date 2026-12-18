package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.mio.core.contentui.render.MarkdownArtifact
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.feature.chat.message.LocalBubbleSelectionEnabled
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import dev.chrisbanes.haze.HazeState

// 正文容器：Markdown 富文本渲染，颜色走气泡 Surface 的 LocalContentColor；
// hazeState 透传给嵌的代码块，htmlEnabled 开启时按白名单渲染 HTML 标签。
@Composable
fun TextPart(
    content: String,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
    preparedArtifact: MarkdownArtifact? = null,
) {
    if (LocalBubbleSelectionEnabled.current) {
        MarkdownText(
            content = content,
            color = LocalContentColor.current,
            modifier = modifier,
            hazeState = hazeState,
            markdownEnabled = markdownEnabled,
            latexEnabled = latexEnabled,
            htmlEnabled = htmlEnabled,
            preparedArtifact = preparedArtifact,
        )
    } else {
        DisableSelection {
            MarkdownText(
                content = content,
                color = LocalContentColor.current,
                modifier = modifier,
                hazeState = hazeState,
                markdownEnabled = markdownEnabled,
                latexEnabled = latexEnabled,
                htmlEnabled = htmlEnabled,
                preparedArtifact = preparedArtifact,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TextPartPreview() {
    MioTheme {
        MarkdownText(
            "## 标题\n这是 **粗体** 与 *斜体* 与 `行内代码`。\n" +
                "- 列表项一\n- 列表项二\n\n> 引用文字\n\n```kotlin\nval x = 1\n```\n\n" +
                "行内公式 \$E = mc^2\$ 混排在正文里。\n\n大公式：\n\$\$\n" +
                "\\int_{-\\infty}^{\\infty} e^{-x^2} \\, dx = \\sqrt{\\pi}\n\$\$"
        )
    }
}

package com.mine.minechat.feature.chat.message.parts

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.feature.chat.message.parts.richtext.MarkdownText
import dev.chrisbanes.haze.HazeState

/**
 * 正文容器：Markdown 富文本渲染（对齐 MR richtext）。
 * 颜色走所在气泡 Surface 的 [LocalContentColor]（用户气泡 onPrimaryContainer / 助手气泡 onSurface），
 * 行内代码 / 链接 / 引用等结构色由 [MarkdownText] 内部走主题槽位。
 * [blur] / [hazeState] 透传给正文里嵌的代码块，使其在毛玻璃开启时同样以真·毛玻璃渲染。
 * [htmlEnabled]（偏好·渲染·HTML）开启时正文里的原生 HTML 标签按白名单渲染（见 [MarkdownText]）。
 */
@Composable
fun TextPart(
    content: String,
    modifier: Modifier = Modifier,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    markdownEnabled: Boolean = true,
    latexEnabled: Boolean = true,
    htmlEnabled: Boolean = false,
) {
    MarkdownText(
        content = content,
        color = LocalContentColor.current,
        modifier = modifier,
        blur = blur,
        hazeState = hazeState,
        markdownEnabled = markdownEnabled,
        latexEnabled = latexEnabled,
        htmlEnabled = htmlEnabled,
    )
}

@Preview(showBackground = true)
@Composable
private fun TextPartPreview() {
    MineChatTheme {
        MarkdownText(
            "## 标题\n这是 **粗体** 与 *斜体* 与 `行内代码`。\n" +
                "- 列表项一\n- 列表项二\n\n> 引用文字\n\n```kotlin\nval x = 1\n```\n\n" +
                "行内公式 \$E = mc^2\$ 混排在正文里。\n\n大公式：\n\$\$\n" +
                "\\int_{-\\infty}^{\\infty} e^{-x^2} \\, dx = \\sqrt{\\pi}\n\$\$"
        )
    }
}
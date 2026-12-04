package com.mine.mio.feature.chat.message.parts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.feature.chat.message.MessageDisplayConfig
import com.mine.mio.feature.chat.message.parts.richtext.MarkdownText
import dev.chrisbanes.haze.HazeState

// 思考正文（与正文同构的增量 Markdown 渲染）：正文支持的所有 Markdown/图片/代码块/公式能力思考区全部原生拥有。
@Composable
internal fun ReasoningContent(
    content: String,
    config: MessageDisplayConfig = MessageDisplayConfig(),
    hazeState: HazeState? = config.hazeState,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        MarkdownText(
            content = content.trimEnd(),
            color = MaterialTheme.textColors.secondary,
            style = MaterialTheme.typography.bodySmall,
            hazeState = hazeState,
            markdownEnabled = config.markdownEnabled,
            latexEnabled = config.latexEnabled,
            htmlEnabled = config.htmlEnabled,
            paginate = false,
        )
    }
}

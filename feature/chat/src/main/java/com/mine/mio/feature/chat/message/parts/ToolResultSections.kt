package com.mine.mio.feature.chat.message.parts

import com.mine.mio.core.contentui.component.ReportExpansionReady
import com.mine.mio.core.contentui.render.LocalBodyStreaming
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.theme.Dimens
import com.mine.mio.core.designsystem.theme.textColors
import com.mine.mio.core.contentui.CodeContent
import com.mine.mio.core.contentui.ContentCompiler
import com.mine.mio.core.contentui.ContentInput
import com.mine.mio.core.contentui.JsonContentCompiler
import com.mine.mio.core.contentui.PreparedCode
import com.mine.mio.core.contentui.rememberContentState
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.LocalReadPart
import com.mine.mio.feature.chat.message.LocalContentDocumentKey
import com.mine.mio.feature.chat.message.streamContentSize
import com.mine.mio.core.contentui.render.MarkdownCodeBlock
import dev.chrisbanes.haze.HazeState

// 工具详情只拥有分区外观和展开回执；格式化、异步保稿和提交交给公共内容层。

// 工具详情分区壳：小标题 + 任意内容体（弹窗各分区的唯一同形容器，标题样式/间距只此一处）。
@Composable
internal fun ToolSection(title: String, content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.textColors.tertiary,
        )
        com.mine.mio.feature.chat.message.parts.richtext.ChatContentEnvironment { content() }
    }
}

// 一个完整格式化来源同时供预览、复制与查看全文；不再叠加工具外层分页。
@Composable
internal fun ToolJsonSection(
    title: String,
    body: String,
    hazeState: HazeState? = null,
    load: (suspend (String) -> String)? = null,
    documentKey: String = title,
    sourceFinished: Boolean = true,
) {
    ToolSection(title = title) {
        val owner = LocalContentDocumentKey.current ?: LocalReadPart.current?.message
        val input = ContentInput("$owner/$documentKey", body, sourceFinished)
        val compiler = if (load == null) JsonContentCompiler else ContentCompiler { request ->
            val source = request.input.text
            PreparedCode(source, load(source), "json")
        }
        val state = rememberContentState(input, compiler)
        val ready = state.committed?.request?.input == input
        val shown = if (state.failure != null) body else state.committed?.value?.text.orEmpty()
        ReportExpansionReady(identity = body, ready = ready || state.failure != null)
        CodeContent(
            state = state,
            modifier = Modifier.streamContentSize(shown, sourceReady = ready || state.failure != null),
            unavailable = { pending ->
                if (pending.failure != null) {
                    CompositionLocalProvider(LocalBodyStreaming provides false) {
                        MarkdownCodeBlock(code = body, language = "json", hazeState = hazeState)
                    }
                } else {
                    Text(text = stringResource(R.string.chat_tool_formatting), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.textColors.secondary)
                }
            },
        ) { code ->
            CompositionLocalProvider(LocalBodyStreaming provides false) {
                MarkdownCodeBlock(code = code.text, language = code.language, hazeState = hazeState, copyText = code.text)
            }
        }
    }
}

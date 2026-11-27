package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.core.contentui.render.MarkdownCodeBlock
import com.mine.mio.core.contentui.render.MarkdownCodeSource
import com.mine.mio.core.contentui.render.markdownCodeSource
import com.mine.mio.feature.chat.R
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichActivationRequest
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.rememberRichContentActivator
import dev.chrisbanes.haze.HazeState

// 代码块提取 + 富内容路由：聊天流统一以代码预览卡呈现；
// 仅 HTML 与开启开关的 Mermaid 在右上角悬浮放大钮，点击进入全屏 WebView 渲染。

@Composable
internal fun MarkdownCodeBlockElement(
    block: DocumentBlock.CodeFence,
    hazeState: HazeState?,
    precomputedSource: MarkdownCodeSource? = null,
) {
    val source = precomputedSource ?: remember(block) { markdownCodeSource(block) }
    val language = source.language
    val code = source.code
    val richContext = LocalRichContentContext.current
    val coordinator = LocalRichContentCoordinator.current
    val route = RichContentRoute.decide(language, richContext?.mermaidEnabled == true && coordinator != null)
    val activate = rememberRichContentActivator()
    val html = route == RichRoute.HtmlSource
    val mermaid = route is RichRoute.Rich && route.language == "mermaid"
    val onExpand: (() -> Unit)? = when {
        activate == null -> null
        html -> ({ activate(RichActivationRequest.Html(source.rawCode)) })
        mermaid -> ({ activate(RichActivationRequest.MermaidSource(code)) })
        else -> null
    }
    val expandDescription = when {
        html -> stringResource(com.mine.mio.core.contentui.R.string.chat_html_open_fullscreen)
        mermaid -> stringResource(R.string.chat_rich_expand)
        else -> null
    }
    MarkdownCodeBlock(
        source = source,
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        hazeState = hazeState,
        copyText = if (html) source.rawCode else code,
        onExpand = onExpand,
        expandContentDescription = expandDescription,
    )
}

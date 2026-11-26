package com.mine.mio.feature.chat.message.parts.richtext

import com.mine.mio.core.contentui.render.MarkdownCodeBlock
import com.mine.mio.core.contentui.render.MarkdownCodeSource
import com.mine.mio.core.contentui.render.markdownCodeSource
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.mio.core.contentui.document.DocumentBlock
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichActivationRequest
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentBlockCard
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.RichRoute
import com.mine.mio.feature.chat.message.parts.richtext.richcontent.rememberRichContentActivator
import dev.chrisbanes.haze.HazeState

// 代码块提取 + 富内容路由：DocumentBlock.CodeFence → language/code 提取（裸围栏 html 嗅探兜底）→ RichContentRoute.decide 分流。
// HTML 直接显示源码，Mermaid 按设置使用快照，其他语言沿用源码卡。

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
    if (route is RichRoute.Rich && richContext != null) {
        RichContentBlockCard(
            blockId = RichBlockId(richContext.messageId, richContext.partIndex, block.codeOrdinal),
            language = route.language,
            code = code,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
        )
    } else {
        val html = route == RichRoute.HtmlSource
        val activate = rememberRichContentActivator()
        MarkdownCodeBlock(
            source = source,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
            copyText = if (html) source.rawCode else code,
            showHtmlActions = html,
            onOpenHtml = if (html && activate != null) {
                { activate(RichActivationRequest.Html(source.rawCode)) }
            } else null,
        )
    }
}

package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.feature.chat.message.LocalSelectingMessageBody
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentActivator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichActivationRequest
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentBlockCard
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichRoute
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element

// 代码块提取 + 富内容路由：<pre> 元素 → language/code 提取（裸围栏 html 嗅探兜底）→ RichContentRoute.decide 分流。
// HTML 直接显示源码，Mermaid 按设置使用快照，其他语言沿用源码卡。


// 裸围栏内容嗅探：文档头是 DOCTYPE/html 即视为 html（剥 BOM/前导注释/空白后截窗，大小写不敏感）。
internal fun looksLikeHtmlDocument(code: String): Boolean {
    var i = 0
    while (i < code.length && (code[i].isWhitespace() || code[i] == '\uFEFF')) i++
    while (code.startsWith("<!--", i)) {
        val end = code.indexOf("-->", i + 4)
        if (end < 0) return false
        i = end + 3
        while (i < code.length && code[i].isWhitespace()) i++
    }
    val head = code.substring(i, minOf(code.length, i + 64)).lowercase()
    if (head.startsWith("<html")) return true
    if (!head.startsWith("<!doctype")) return false
    // doctype 名后必须是空白 / `>` / 窗口截断（防 `<!doctypex` 这类误判）
    val next = head.getOrNull(9)
    return next == null || next.isWhitespace() || next == '>'
}

internal data class MarkdownCodeSource(val language: String, val code: String, val rawCode: String = code) {
    val totalLines = code.count { it == '\n' } + 1
    val preview = if (totalLines > CodePreviewLines) {
        code.lineSequence().take(CodePreviewLines).joinToString("\n")
    } else {
        code
    }
}

internal fun markdownCodeSource(element: Element): MarkdownCodeSource {
    val codeElement = element.selectFirst("code")
    val languageRaw = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val raw = codeElement?.wholeText() ?: element.wholeText()
    val code = raw.trimEnd('\n')
    // 无语言标记的裸围栏：头部嗅探兜底识别整份 html 文档，与显式 ```html 同道；有显式语言不受影响。
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    return MarkdownCodeSource(language, code, raw)
}

@Composable
internal fun MarkdownCodeBlockElement(element: Element, hazeState: HazeState?) {
    val artifact = LocalMarkdownArtifact.current
    val source = artifact?.codeBlocks?.get(element)
        ?: remember(element) { markdownCodeSource(element) }
    val language = source.language
    val code = source.code
    val richContext = LocalRichContentContext.current
    val coordinator = LocalRichContentCoordinator.current
    val ordinal = LocalRichBlockOrdinals.current?.get(element)
    val route = RichContentRoute.decide(language, richContext?.mermaidEnabled == true && coordinator != null)
    if (route is RichRoute.Rich && richContext != null && ordinal != null) {
        RichContentBlockCard(
            blockId = RichBlockId(richContext.messageId, richContext.partIndex, ordinal),
            language = route.language, code = code,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
        )
    } else {
        val html = route == RichRoute.HtmlSource
        val activate = LocalRichContentActivator.current
        MarkdownCodeBlock(
            source = source,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            hazeState = hazeState,
            copyText = if (html) source.rawCode else code,
            showHtmlActions = html && !LocalSelectingMessageBody.current,
            onOpenHtml = if (html && activate != null) {
                { activate(RichActivationRequest.Html(richContext?.messageId, source.rawCode)) }
            } else null,
        )
    }
}

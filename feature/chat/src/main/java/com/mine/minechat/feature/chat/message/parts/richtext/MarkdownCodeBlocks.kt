package com.mine.minechat.feature.chat.message.parts.richtext

import android.util.Log
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.chat.BuildConfig
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentBlockCard
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichRoute
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element

// 代码块提取 + 富内容路由：<pre> 元素 → language/code 提取（裸围栏 html 嗅探兜底）→ RichContentRoute.decide 分流。
// html/htm 与 mermaid 走富内容卡，其余照旧源码卡；前置门缺位时保持历史行为。

private const val TAG = "MineChatMarkdown"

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

@Composable
internal fun MarkdownCodeBlockElement(element: Element, blur: Boolean, hazeState: HazeState?) {
    val codeElement = element.selectFirst("code")
    val languageRaw = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val code = codeElement?.wholeText()?.trimEnd('\n') ?: element.wholeText().trimEnd('\n')
    // 无语言标记的裸围栏：头部嗅探兜底识别整份 html 文档，与显式 ```html 同道；有显式语言不受影响。
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    // 调试日志埋点：只留一行摘要，release 侧整段移除（BuildConfig.DEBUG 常量折叠）
    if (BuildConfig.DEBUG) {
        Log.d(TAG, "codeBlock: language=[$language], code=${code.length} chars")
    }
    // 富内容路由分流：html/htm 与 mermaid 走富卡，其余照旧源码卡
    val richContext = LocalRichContentContext.current
    val coordinator = LocalRichContentCoordinator.current
    val ordinal = LocalRichBlockOrdinals.current?.get(element)
    val route = if (richContext != null && coordinator != null)
        RichContentRoute.decide(language, richContext.mermaidEnabled, richContext.richHtmlEnabled)
    else RichRoute.PlainCode
    if (language == "html" || language == "mermaid") { // TODO(debug) 复现诊断（结案后移除）：html/mermaid 块的分流现场
        val why = when {
            richContext == null -> "无消息语境"
            coordinator == null -> "无协调器"
            ordinal == null -> "无块序号"
            route is RichRoute.PlainCode -> "开关关(${if (language == "html") "html" else "mermaid"})"
            else -> "富路由"
        }
        MineLog.w("RichRepro", "分流: lang=$language len=${code.length} route=${route::class.simpleName} why=$why ctx=${richContext?.messageId}/p${richContext?.partIndex}")
    }
    if (route is RichRoute.Rich && richContext != null && ordinal != null) {
        RichContentBlockCard(
            blockId = RichBlockId(richContext.messageId, richContext.partIndex, ordinal),
            language = route.language, code = code,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            blur = blur, hazeState = hazeState,
        )
    } else {
        MarkdownCodeBlock(
            code = code, language = language,
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            blur = blur, hazeState = hazeState,
        )
    }
}

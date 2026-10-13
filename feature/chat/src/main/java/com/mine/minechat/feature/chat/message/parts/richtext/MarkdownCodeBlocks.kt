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

/**
 * 代码块提取 + 富内容路由（2026-10-11 自 MarkdownBlocks.kt 拆出守 300 硬门；行为零变）：
 * `<pre>` 元素 → language/code 提取（裸围栏 html 嗅探兜底）→ [RichContentRoute.decide] 分流
 * （html/htm → B 类③、mermaid → A 类③、其余照旧源码卡）。前置门 = 消息语境（开关+块标识）+
 * 协调器 + 块序号；任一缺位 = 历史行为零改动。
 */

private const val TAG = "MineChatMarkdown"

/**
 * 裸围栏内容嗅探（症状①兜底，见 [MarkdownCodeBlockElement]）：文档头是 DOCTYPE/html 即视为 html。
 * 变体扫描（2026-10-12）暴露三类漏判并已吸收：① 前导注释/长噪音把文档头挤出 64 字符窗口
 * （先剥 BOM / 前导空白 / 连续注释再截窗）；② `<!doctype` 后多空格或 `>` 直接收尾（不再精确串匹配
 * `"<!doctype html"`）；③ 大小写混写（前窗已 lowercase）。
 */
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
    // 2026-10-11 症状①：ST 角色卡开场白惯例用**裸围栏**（``` 无语言标记，真机实证 lang=[]）包整份
    // html 文档 → 语言提取成 plaintext、永远进不了富路由。无语言时头部嗅探兜底（<!DOCTYPE html /
    // <html 开头 = html），与模型显式 ```html 同道；有显式语言不受影响。
    val language = if (languageRaw == "plaintext" && looksLikeHtmlDocument(code)) "html" else languageRaw
    // ===== 日志埋点：抓「围栏 info → language/code 提取」对比用 =====
    // 只留一行摘要：旧版每次解析 dump 整个 <pre> 的 outerHtml + 全文代码（流式期每 delta 一次），
    // KB 级字符串拼接 + logcat IO 本身就是账单（同 MarkdownMath.parseMarkdown 的处理）
    // release 侧整段移除（BuildConfig.DEBUG 常量折叠）
    if (BuildConfig.DEBUG) {
        Log.d(TAG, "codeBlock: language=[$language], code=${code.length} chars")
    }
    // ===== 富内容路由（方案 §3.2）：html/htm → B 类③、mermaid → A 类③、其余照旧源码卡 =====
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

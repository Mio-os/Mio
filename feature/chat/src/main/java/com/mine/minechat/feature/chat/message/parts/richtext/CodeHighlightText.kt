package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.mine.minechat.core.highlight.CodeHighlighter
import com.mine.minechat.core.highlight.HighlightToken
import com.mine.minechat.core.designsystem.theme.CodeHighlightColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// 高亮引擎单例（不走 Koin；引擎无共享可变状态，并发共用安全）。
private val codeHighlighter by lazy { CodeHighlighter() }

// 着色长度上限：超长代码块退化为纯文本（不是错误，只是没有高亮）。
// 2026-11-08 8192→50000：tokenize/建串恒在 Default 后台，上限只护怪物块的布局/内存；
// 撤分页后整块超限连坐着色消失（用户实报 JS 块无高亮），1 万字符级块应正常着色。
private const val MaxHighlightChars = 50_000

// B 去抖·静默档：内容稳定满此时长才 tokenize 终版。
private const val SETTLE_MS = 50L

// B 去抖·追踪档：增长期内至多每此时长刷一版着色（粗粒度逐段上色，不闪）。
private const val PERIOD_MS = 250L

// 代码 → 着色文本的异步组合入口（代码块语法着色唯一入口）：tokenize 在 Dispatchers.Default 跑；
// 初值同步求（缓存命中/空串/超长即终值，未命中先上前缀续接着色、Default 侧补色后替换）；
// 流式增长期按 B 去抖压 tokenize 频率；结果经 HighlightCache 组合外缓存（键含 colors，主题切换失效重算）。
// 三层退化：空串 → 空文本；超长 → 纯文本；未收录语言 → 全 Plain（等价纯文本）。
@Composable
internal fun rememberHighlightedAsync(
    code: String,
    language: String,
    colors: CodeHighlightColors,
): State<AnnotatedString> {
    // 初值同步求：缓存命中 = 最终值；未命中走前缀续接（旧着色前缀 + 新增尾巴素色，颜色不整块掉）
    val sticky = remember { StickyHighlight() }
    val state = remember(code, language, colors) {
        val cached = HighlightCache.get(code, language, colors)
        val initial = cached ?: sticky.continued(code, language, colors)
        if (cached != null) sticky.record(code, language, colors, cached)
        mutableStateOf(initial)
    }
    // 上次实际 tokenize 时刻（无键 remember——跨 code 变更存活的去抖计时器；离开组合自然重置，0 = 首见即着色）
    val lastTokenizeAt = remember { mutableLongStateOf(0L) }
    LaunchedEffect(code, language, colors) {
        if (code.isEmpty() || code.length > MaxHighlightChars) return@LaunchedEffect
        HighlightCache.get(code, language, colors)?.let {
            state.value = it // 竞态补全：初值算完后同键已被他方入缓存——直接采用
            sticky.record(code, language, colors, it)
            return@LaunchedEffect
        }
        // B 去抖两档：追踪档立即刷 / 静默档 delay 等稳定
        val sinceTokenizeMs = (System.nanoTime() - lastTokenizeAt.longValue) / 1_000_000
        if (sinceTokenizeMs < PERIOD_MS) delay(SETTLE_MS)
        val built = withContext(Dispatchers.Default) { buildHighlightedString(code, language, colors) }
        lastTokenizeAt.value = System.nanoTime()
        HighlightCache.put(code, language, colors, built)
        state.value = built
        sticky.record(code, language, colors, built)
    }
    return state
}

// 前缀续接持有器（非 Compose 态：旧着色值无需触发重组）。
private class StickyHighlight {
    var code: String? = null
    var language: String? = null
    var colors: CodeHighlightColors? = null
    var highlighted: AnnotatedString? = null

    // 记录一版已上屏的着色（缓存命中或 tokenize 落地时）。
    fun record(code: String, language: String, colors: CodeHighlightColors, highlighted: AnnotatedString) {
        this.code = code; this.language = language; this.colors = colors; this.highlighted = highlighted
    }

    // 纯前缀续接：同语言同配色且新输入以旧输入为前缀 → 旧着色前缀 + 新增尾巴素色拼接；否则整串素色。
    fun continued(code: String, language: String, colors: CodeHighlightColors): AnnotatedString {
        val prefix = this.code ?: return AnnotatedString(code)
        if (this.language != language || this.colors != colors || !code.startsWith(prefix)) return AnnotatedString(code)
        val stale = highlighted ?: return AnnotatedString(code)
        val tail = code.substring(prefix.length)
        if (tail.isEmpty()) return stale
        return buildAnnotatedString {
            append(stale)
            append(tail)
        }
    }
}

private fun buildHighlightedString(
    code: String,
    language: String,
    colors: CodeHighlightColors,
): AnnotatedString = buildAnnotatedString {
    codeHighlighter.highlight(code, language).forEach { token ->
        when (token) {
            is HighlightToken.Plain -> append(token.content)
            is HighlightToken.Styled -> withStyle(styleForScopeTier(token.type, colors)) {
                append(token.content)
            }
        }
    }
}

// 把 token 的 scope 解析成 SpanStyle：scope 可带层级（title.function 等），
// 先整串查表，未命中逐层回退到父 scope，耗尽则用 fallback。
private fun styleForScopeTier(type: String, colors: CodeHighlightColors): SpanStyle {
    var scope = type
    while (true) {
        styleForScope(scope, colors)?.let { return it }
        val separator = scope.lastIndexOf('.')
        if (separator == -1) return SpanStyle(color = colors.fallback)
        scope = scope.substring(0, separator)
    }
}

// scope → 样式表（槽位分配与 Atom One 官方主题的 class→色分组一致，溯源见 core/highlight/NOTICE.md）；
// 若干 scope 刻意共用一个色槽，是官方主题的既定映射。
private fun styleForScope(scope: String, colors: CodeHighlightColors): SpanStyle? = when (scope) {
    "comment", "quote" -> SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic)

    "keyword", "doctag", "formula" -> SpanStyle(color = colors.keyword)

    "string", "regexp", "addition" -> SpanStyle(color = colors.string)

    "attribute" -> SpanStyle(color = colors.attrValue)

    "attr", "template-variable" -> SpanStyle(color = colors.attrName)

    "number", "type", "selector-class", "selector-attr", "selector-pseudo" ->
        SpanStyle(color = colors.number)

    "literal", "char", "operator" -> SpanStyle(color = colors.operator)

    "built_in" -> SpanStyle(color = colors.className)

    "title", "function", "symbol", "bullet", "link", "meta", "selector-id" ->
        SpanStyle(color = colors.function)

    "section", "name", "selector-tag", "deletion", "subst", "property" ->
        SpanStyle(color = colors.property)

    "tag" -> SpanStyle(color = colors.tag)

    "variable" -> SpanStyle(color = colors.variable)

    "punctuation", "params" -> SpanStyle(color = colors.punctuation)

    "emphasis" -> SpanStyle(color = colors.fallback, fontStyle = FontStyle.Italic)

    "strong" -> SpanStyle(color = colors.fallback, fontWeight = FontWeight.Bold)

    else -> null
}
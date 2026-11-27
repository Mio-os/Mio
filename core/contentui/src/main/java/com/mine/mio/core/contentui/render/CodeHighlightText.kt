package com.mine.mio.core.contentui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.mine.mio.core.designsystem.format.codeSpanStyleFor
import com.mine.mio.core.highlight.CodeHighlighter
import com.mine.mio.core.highlight.HighlightToken
import com.mine.mio.core.designsystem.theme.CodeHighlightColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// 高亮引擎单例（不走 Koin；引擎无共享可变状态，并发共用安全）。
private val codeHighlighter by lazy { CodeHighlighter() }

// B 去抖·追踪档：超长全文增长期内至多每此时长刷一版着色；
// 50 行预览窗内（<= 4,000 字）词法扫描仅 ~0.5–1.5ms，首帧直接同步着色，彻底消除冷进屏/换语言/正则改写时的素色闪烁。
private const val PERIOD_MS = 250L
internal const val SyncHighlightMaxChars = 4_000

// 后台完整词法着色保留跨行状态；短预览同步出彩防闪烁，超长全文异步限频，稳定结果经共享字节预算仓复用。
@Composable
internal fun rememberHighlightedAsync(
    code: String,
    language: String,
    colors: CodeHighlightColors,
    cacheable: Boolean = LocalCacheableContent.current,
): State<AnnotatedString> {
    val sticky = remember { StickyHighlight() }
    val state = remember(code, language, colors, cacheable) {
        val cached = HighlightCache.get(code, language, colors)
        val initial = when {
            code.isEmpty() -> AnnotatedString("")
            cached != null -> cached
            sticky.exact(code, language, colors) != null -> {
                val hit = sticky.exact(code, language, colors)!!
                if (cacheable) HighlightCache.put(code, language, colors, hit)
                hit
            }
            code.length <= SyncHighlightMaxChars -> {
                val built = buildHighlightedString(code, language, colors)
                if (cacheable) HighlightCache.put(code, language, colors, built)
                built
            }
            else -> sticky.continued(code, language, colors)
        }
        if (code.isNotEmpty() && (cached != null || code.length <= SyncHighlightMaxChars)) {
            sticky.record(code, language, colors, initial)
        }
        mutableStateOf(initial)
    }
    // 上次实际 tokenize 时刻（无键 remember——跨 code 变更存活的去抖计时器；离开组合自然重置，0 = 首见即着色）
    val lastTokenizeAt = remember { mutableLongStateOf(0L) }
    LaunchedEffect(code, language, colors, cacheable) {
        if (code.isEmpty() || code.length <= SyncHighlightMaxChars) return@LaunchedEffect
        HighlightCache.get(code, language, colors)?.let {
            state.value = it // 竞态补全：初值算完后同键已被他方入缓存——直接采用
            sticky.record(code, language, colors, it)
            return@LaunchedEffect
        }
        sticky.exact(code, language, colors)?.let {
            if (cacheable) HighlightCache.put(code, language, colors, it)
            state.value = it
            return@LaunchedEffect
        }
        // 以真实上次完成时刻限频；追加重启不会把 250ms 缩成固定 50ms。
        val sinceTokenizeMs = (System.nanoTime() - lastTokenizeAt.longValue) / 1_000_000
        if (!cacheable && sinceTokenizeMs < PERIOD_MS) delay(PERIOD_MS - sinceTokenizeMs)
        val built = prepareHighlighted(code, language, colors, cacheable)
        lastTokenizeAt.longValue = System.nanoTime()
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
    fun exact(code: String, language: String, colors: CodeHighlightColors): AnnotatedString? =
        highlighted.takeIf { this.code == code && this.language == language && this.colors == colors }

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

internal fun buildHighlightedString(
    code: String,
    language: String,
    colors: CodeHighlightColors,
): AnnotatedString = buildAnnotatedString {
    codeHighlighter.highlight(code, language).forEach { token ->
        when (token) {
            is HighlightToken.Plain -> append(token.content)
            is HighlightToken.Styled -> withStyle(codeSpanStyleFor(token.type, colors)) {
                append(token.content)
            }
        }
    }
}

internal suspend fun prepareHighlighted(code: String, language: String, colors: CodeHighlightColors,
    cacheable: Boolean): AnnotatedString = if (cacheable) HighlightCache.prepare(code, language, colors) {
    buildHighlightedString(code, language, colors)
} else withContext(com.mine.mio.core.contentui.ContentPreparationDispatcher) { buildHighlightedString(code, language, colors) }

// scope → SpanStyle 映射已上提到 core:designsystem/format/CodeSpanStyles.kt（2026-11-14）：
// 编辑器成为第二个消费方后触发两次法则，映射只能有一份，否则配色必然漂移。

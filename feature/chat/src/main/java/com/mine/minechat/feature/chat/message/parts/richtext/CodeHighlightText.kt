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

/**
 * 高亮引擎单例。
 *
 * 不走 Koin：同 [MarkdownMath] 的 `private val parser by lazy`——本项目对「解析器类引擎」的既有写法
 * （带注入依赖的服务才进 DI）。引擎无共享可变状态（每次调用自建 Matcher），主线程与异步路径
 * 并发共用天然安全。
 */
private val codeHighlighter by lazy { CodeHighlighter() }

/**
 * 着色长度上限（对齐 MR 的 `MAX_CODE_LENGTH` 量级思路）：超长代码块直接退化为纯文本。
 *
 * 聊天场景的代码块几乎不会接近这个量级，命中即说明是「贴了一大段源码」而非值得着色的内容。
 * 2026-10-05 定 4096（当时护主线程）；**2026-10-07 放宽到 8192**（用户拍板）——tokenize 已在
 * [Dispatchers.Default] + 配套 B 去抖（见 [rememberHighlightedAsync]）把流式期每帧全量成本
 * 压到「至多每 [PERIOD_MS] 一次」，上限翻倍的增量代价已被去抖吸收。
 * ⚠ 最坏情况 = 退化回**没有高亮的样子**（本功能上线前的行为），不是错误。
 */
private const val MaxHighlightChars = 8192

/** B 去抖·静默档（2026-10-07）：内容稳定满此时长才 tokenize 终版——增长期内每帧的重启只取消一个 delay，零 tokenize。 */
private const val SETTLE_MS = 50L

/** B 去抖·追踪档（2026-10-07）：增长期内至多每此时长刷一版着色（流式视觉 = 粗粒度逐段上色，不闪）。 */
private const val PERIOD_MS = 250L

/**
 * 代码 → 着色文本的**异步**组合入口（代码块语法着色的唯一入口；2026-10-05 主线程减负改造 +
 * 2026-10-07 B 去抖）。tokenize 从组合期搬进 [Dispatchers.Default]——旧形态 = 每次重组在组合期
 * 同步跑「分词 + 建 AnnotatedString」，流式大代码块每帧在主线程全量付账（性能文档 §5.4 ⚠ 行的最后一项）。
 *
 * 三层退化不变：空串 → 空文本；超 [MaxHighlightChars]（8192） → 纯文本；未收录语言 → 引擎全
 * [HighlightToken.Plain]（等价纯文本）。逐帧行为：
 *  - **同步终值（零闪烁）**：缓存命中 / 空串 / 超长 → [State.value] 初值即最终值（滚回已读 = 命中即返）；
 *  - **先上屏后着色**：缓存未命中 → 初值 = 前缀续接（旧着色前缀 + 新增尾巴素色，2026-10-11——
 *    旧形态整块素色占位在流式期每 delta 掉色再补 = 颜色明灭闪）；无前缀可续（首见/改写/换语言）
 *    才纯文本占位，Default 侧补色后替换。
 *  - **B 去抖（2026-10-07）**：流式增长期内代码每变一次，`LaunchedEffect` 键变更重启一次——CPU
 *    tokenize 循环无挂起点、取消只在跑完后生效，旧形态等于**每 delta 白付一次全量 tokenize**（4K 时
 *    1~3ms/帧无感，8K 后 2~6ms×60fps 不可接受）。两档去抖：距上次 tokenize ≥ [PERIOD_MS]（增长中）
 *    → 立即刷一版（着色以 ~4fps 粗粒度追踪流式，视觉仍是逐段上色）；否则 `delay([SETTLE_MS])`
 *    ——若期间内容再变，本 effect 被键变更取消（**只付一个 delay 的取消、零 tokenize**），内容稳定
 *    满 50ms 才跑终版。净效果：增长期 tokenize 次数从每帧 → 至多每 250ms 一次 + 终版一次。
 *    tokenize 途中新 delta 到达时旧计算仍会跑完，但 `state` 键随内容换新（remember 键）⇒ 旧结果
 *    不回写当前屏，仅白跑一次（去抖后此情形已罕见）。
 *
 * 结果经 [HighlightCache] 组合外缓存（读写整体加锁，线程安全）：流式落定的内容自动入缓存，
 * 滚回即命中。键含 [colors]（data class 结构相等）——主题/明暗切换自动失效重算。
 */
@Composable
internal fun rememberHighlightedAsync(
    code: String,
    language: String,
    colors: CodeHighlightColors,
): State<AnnotatedString> {
    // 初值同步求：缓存命中 = 最终值；未命中 / 空串 / 超长 = 纯文本（后两者本身就是终值）。
    // 前缀续接（2026-10-11 闪色根治）：流式增长 = 整串精确键**结构性必 miss**（每个 delta 都是
    // 新字符串）⇒ 旧形态每 delta 整块掉回素色、下版 tokenize 再上色 = 颜色整体明灭。续接判据
    // 同 DisplaySkin「不回落原文的流式续接」：上一版着色的输入是本帧输入的纯前缀 ⇒ 旧着色
    // 前缀 + 新增尾巴素色拼接（文字逐字照常长，颜色不整块掉；尾巴由下一版 tokenize 补色）。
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
            state.value = it // 竞态补全：初值算完后同键已被他方入缓存（计算先落地）——直接采用
            sticky.record(code, language, colors, it)
            return@LaunchedEffect
        }
        // B 去抖两档（见函数 KDoc）：追踪档立即刷 / 静默档 delay 等稳定（增长期重启只取消 delay）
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

/** 前缀续接持有器（非 Compose 态：旧着色值无需触发重组，本帧状态已订阅；同 DisplaySkin.LastShown 模式）。 */
private class StickyHighlight {
    var code: String? = null
    var language: String? = null
    var colors: CodeHighlightColors? = null
    var highlighted: AnnotatedString? = null

    /** 记录一版已上屏的着色（缓存命中或 tokenize 落地时）。 */
    fun record(code: String, language: String, colors: CodeHighlightColors, highlighted: AnnotatedString) {
        this.code = code; this.language = language; this.colors = colors; this.highlighted = highlighted
    }

    /** 纯前缀续接：同语言同配色且新输入以旧输入为前缀 → 旧着色前缀 + 新增尾巴素色拼接；否则整串素色。 */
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

/**
 * 把 token 的 scope 解析成 [SpanStyle]。
 *
 * scope 沿用 highlight.js 词表且可以带层级（`title.function`、`char.escape`）。**逐层回退到父 scope**
 * 是上游 CSS 主题的做法（它给每一层各发一个 class），这里照搬 MR 的同款回退逻辑：先整串查表，未命中
 * 就去掉最后一段再查，直到命中或耗尽，耗尽则用 `fallback`。
 */
private fun styleForScopeTier(type: String, colors: CodeHighlightColors): SpanStyle {
    var scope = type
    while (true) {
        styleForScope(scope, colors)?.let { return it }
        val separator = scope.lastIndexOf('.')
        if (separator == -1) return SpanStyle(color = colors.fallback)
        scope = scope.substring(0, separator)
    }
}

/**
 * scope → 样式表（scope→槽位分配与 Atom One 官方主题的 class→色分组一致；溯源登记见
 * `core/highlight/NOTICE.md` ②）。
 *
 * 所以若干 scope **刻意共用**一个色槽——这是官方主题的既定映射，不是遗漏：`title` 与 `function`
 * 同为蓝、`section`/`name`/`property` 同为红，等等。因此 `className` 色槽实际由 `built_in` 消费，
 * 而 `title.class` 会回退到父级 `title`（蓝）。
 */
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
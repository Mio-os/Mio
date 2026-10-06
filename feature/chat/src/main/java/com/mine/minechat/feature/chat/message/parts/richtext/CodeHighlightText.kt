package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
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
 * 着色长度上限（对齐 MR 的 `MAX_CODE_LENGTH`）：超长代码块直接退化为纯文本。
 *
 * 聊天场景的代码块几乎不会接近这个量级，命中即说明是「贴了一大段源码」而非值得逐帧着色的内容。
 * ⚠ 最坏情况 = 退化回**没有高亮的样子**（本功能上线前的行为），不是错误。
 */
private const val MaxHighlightChars = 4096

/**
 * 代码 → 着色文本的**异步**组合入口（代码块语法着色的唯一入口；2026-10-05 主线程减负改造）。
 *
 * tokenize 从组合期搬进 [Dispatchers.Default]——旧形态 = 每次重组在组合期同步跑「分词 + 建
 * AnnotatedString」，流式大代码块每帧在主线程全量付账（性能文档 §5.4 ⚠ 行的最后一项）。
 *
 * 三层退化不变：空串 → 空文本；超 [MaxHighlightChars] → 纯文本；未收录语言 → 引擎全
 * [HighlightToken.Plain]（等价纯文本）。逐帧行为：
 *  - **同步终值（零闪烁）**：缓存命中 / 空串 / 超长 → [State.value] 初值即最终值（滚回已读 = 命中即返）；
 *  - **先上屏后着色**：缓存未命中 → 初值 = 新代码的纯文本占位（即时可见、不卡帧），Default 侧补色后
 *    替换。流式期着色滞后 1~2 帧：小代码块 tokenize 亚毫秒、视觉不可察；大代码块用「着色慢半拍」换
 *    「滚动/流式不掉帧」。tokenize 本身不可取消，但被 [MaxHighlightChars] 封顶 + `withContext`
 *    取消语义（取消在挂起点生效，旧计算结果不会写回）⇒ 流式连发键变更时旧计算最多白跑一帧量。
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
    // 初值同步求：缓存命中 = 最终值；未命中 / 空串 / 超长 = 纯文本（后两者本身就是终值）
    val state = remember(code, language, colors) {
        mutableStateOf(HighlightCache.get(code, language, colors) ?: AnnotatedString(code))
    }
    LaunchedEffect(code, language, colors) {
        if (code.isEmpty() || code.length > MaxHighlightChars) return@LaunchedEffect
        HighlightCache.get(code, language, colors)?.let {
            state.value = it // 竞态补全：初值算完后同键已被他方入缓存（计算先落地）——直接采用
            return@LaunchedEffect
        }
        val built = withContext(Dispatchers.Default) { buildHighlightedString(code, language, colors) }
        HighlightCache.put(code, language, colors, built)
        state.value = built
    }
    return state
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
package com.mine.minechat.feature.chat.message.parts.richtext

import android.util.Log
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import com.mine.minechat.core.model.log.ProbeGate
import com.mine.minechat.core.renderengine.latex.LatexInlineMeasurer
import com.mine.minechat.feature.chat.BuildConfig
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser
import java.net.URI

// 代码段（围栏 + 行内代码）保护：抽取公式时跳过，避免把代码里的 $ 当公式
private val CODE_REGEX = Regex("```[\\s\\S]*?```|`[^`\\n]*`")
// 块公式定界符：$$…$$（TeX 原始）与 \[…\]（LaTeX 推荐，跨行）
private val BLOCK_MATH_REGEXES = listOf(
    Regex("\\$\\$([\\s\\S]+?)\\$\\$"),
    Regex("\\\\\\[([\\s\\S]+?)\\\\\\]"),
)
// 行内公式定界符：$…$（TeX 原始，非 $$）与 \(…\)（LaTeX 推荐，单行）
private val INLINE_MATH_REGEXES = listOf(
    Regex("\\$(?!\\$)([^$\\n]+?)\\$(?!\\$)"),
    Regex("\\\\\\(([^\\n]+?)\\\\\\)"),
)
// 公式占位符： + (B|I) + idx + 
private val MATH_PLACEHOLDER_REGEX = Regex("([BI])(\\d+)")

// 日志埋点全局 TAG（adb logcat -s MineChatMarkdown 过滤）
private const val TAG = "MineChatMarkdown"

// GFM flavour + 软换行升格硬换行：段内单个 \n（AST 中为 EOL 叶）输出 <br />（对齐 ST breaks:true 语义，
// 开场白/正文的单换行不再被 jsoup text() 归一化成空格；0.7.3 无官方 HardBreaksTransformation，覆写 HTML 生成表实现）
// internal：供单测用**线上真 flavour**（否则测试只能用裸 GFM，看不见段内 EOL→br 这条覆写）
internal val flavour by lazy {
    object : GFMFlavourDescriptor(makeHttpsAutoLinks = true, useSafeLinks = true) {
        override fun createHtmlGeneratingProviders(
            linkMap: LinkMap,
            baseURI: URI?,
        ): Map<IElementType, GeneratingProvider> =
            super.createHtmlGeneratingProviders(linkMap, baseURI) +
                mapOf(MarkdownTokenTypes.EOL to BrOnParagraphEolProvider)
    }
}

/** 段落内 EOL → <br />（与库内 HARD_LINE_BREAK 生成器同款输出，下游 appendInline 的 "br" 分支接住）；
 *  顶层块间 / 代码围栏等其它 EOL 照旧输出原始 "\n"，避免段间多出 <br />。 */
private object BrOnParagraphEolProvider : GeneratingProvider {
    override fun processNode(visitor: HtmlGenerator.HtmlGeneratingVisitor, text: String, node: ASTNode) {
        if (node.parent?.type == MarkdownElementTypes.PARAGRAPH) {
            visitor.consumeHtml("<br />")
        } else {
            visitor.consumeHtml("\n")
        }
    }
}

internal val parser by lazy { MarkdownParser(flavour) }

/** 解析结果：HTML（喂 jsoup）+ 按出现顺序抽取的公式源码（占位符 idx → latex）。 */
internal data class Parsed(
    val html: String,
    val formulas: List<String>,
)

/** Markdown 全文 → 抽取公式占位 → 转 HTML；[latex] 关闭时跳过公式抽取，$…$/$$…$$ 按原文渲染。 */
internal fun parseMarkdown(content: String, latex: Boolean = true): Parsed {
    // 流式半标签防闪烁（方案④）：尾碎片本帧不入库，标签补全的下一帧自愈
    // + 围栏行保护（2026-10-12 真机实证）：HTML 块会吞掉紧邻的围栏行，见 [protectFenceLines]
    val source = protectFenceLines(holdTrailingHalfTag(content))
    val formulas = mutableListOf<String>()
    val processed = if (latex) extractMath(source, formulas) else source
    val html = HtmlGenerator(processed, parser.buildMarkdownTreeFromString(processed), flavour).generateHtml()
    // ===== 日志埋点：抓「原始内容 → 解析 HTML」对比用 =====
    // 只留一行摘要：旧版每次解析全文 dump 原文+HTML（流式期每 delta 一次、冷绑定在主线程），KB 级字符串拼接 + logcat IO 本身就是账单
    // release 侧整段移除（BuildConfig.DEBUG 常量折叠）：本行每次解析都跑，而流式期解析每 delta 一次
    if (BuildConfig.DEBUG) {
        Log.d(TAG, "parseMarkdown: content=${content.length} chars → html=${html.length} chars, formulas=${formulas.size}")
    }
    return Parsed(html, formulas)
}

/**
 * 流式半标签防闪烁（方案④）：截掉内容尾部未闭合的标签碎片（`<sp`、`<details open`、
 * `<span style="color:` 过半、`</span`、`<!--` 之半），本帧不喂解析器——否则 jsoup 自动补全会
 * 闪一帧空折叠卡/半截样式 span，标签补全的下一帧自愈。只认尾部的「标签形」碎片：`<` 后接
 * ASCII 字母/斜杠/感叹号且直到串尾无 `>`；`a <`、裸 `<`、`<中文` 等合法尾文本不动。纯函数 JVM 可测。
 */
internal fun holdTrailingHalfTag(content: String): String {
    val lt = content.lastIndexOf('<')
    if (lt < 0 || content.indexOf('>', lt) >= 0) return content
    val next = content.getOrNull(lt + 1) ?: return content
    val tagStart = next in 'a'..'z' || next in 'A'..'Z' || next == '/' || next == '!'
    return if (tagStart) content.substring(0, lt) else content
}

/** 把 $$…$$ / \[…\]（块）与 $…$ / \(…\)（行内）抽成占位符（跳过代码段），公式源码按序入 [formulas]。 */
internal fun extractMath(content: String, formulas: MutableList<String>): String {
    val protected = CODE_REGEX.findAll(content).map { it.range }.toList()
    fun intersects(a: IntRange, b: IntRange) = a.first <= b.last && b.first <= a.last
    val hits = buildList {
        BLOCK_MATH_REGEXES.forEach { regex ->
            regex.findAll(content).forEach { m ->
                if (protected.none { intersects(m.range, it) }) add(Triple(m.range, m.groupValues[1], true))
            }
        }
        INLINE_MATH_REGEXES.forEach { regex ->
            regex.findAll(content).forEach { m ->
                if (protected.none { intersects(m.range, it) }) add(Triple(m.range, m.groupValues[1], false))
            }
        }
    }.sortedBy { it.first.first }
    hits.forEach { formulas.add(it.second.trim()) }
    val sb = StringBuilder(content)
    for (i in hits.indices.reversed()) {
        val (range, _, block) = hits[i]
        sb.replace(range.first, range.last + 1, "${if (block) "B" else "I"}$i")
    }
    return sb.toString()
}

/** 若整段文本是单一「块公式占位符」，返回其 latex；否则 null（交给行内渲染）。 */
internal fun blockMathLatex(text: String, formulas: List<String>): String? {
    val m = Regex("^\\s*B(\\d+)\\s*$").find(text) ?: return null
    return formulas.getOrNull(m.groupValues[1].toInt())
}

/** 把含「行内公式占位符」的文本 append 进 builder，公式经引擎测量器转 InlineTextContent。
 *  [measurer] 由调用方在 composition 创建后下传（构造依赖 TextMeasurer/Density）；本函数自身同步非 Composable。 */
internal fun AnnotatedString.Builder.appendMathAware(
    text: String,
    formulas: List<String>,
    inlineContents: MutableMap<String, InlineTextContent>,
    measurer: LatexInlineMeasurer,
    textStyle: TextStyle,
    color: Color,
) {
    var last = 0
    MATH_PLACEHOLDER_REGEX.findAll(text).forEach { m ->
        if (m.range.first > last) append(text.substring(last, m.range.first))
        val latex = formulas.getOrNull(m.groupValues[2].toInt())
        if (latex != null) {
            appendMathInline(latex, inlineContents, measurer, textStyle, color)
        } else {
            append(m.value)
        }
        last = m.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

private fun AnnotatedString.Builder.appendMathInline(
    latex: String,
    inlineContents: MutableMap<String, InlineTextContent>,
    measurer: LatexInlineMeasurer,
    textStyle: TextStyle,
    color: Color,
) {
    val key = "math:$latex"
    if (inlineContents.containsKey(key)) {
        appendInlineContent(key)
        return
    }
    // 占位与实际渲染同源测量（引擎内置 LRU 缓存）；预估字号与正文一致，高瘦公式（分式/根号）不溢出
    val resolvedFont = textStyle.fontSize.takeOrElse { 16.sp }
    val content = measurer.inlineContent(latex, resolvedFont, color)
    if (content != null) {
        appendInlineContent(key)
        inlineContents[key] = content
    } else {
        // 测量失败（空/非法 latex）→ 字面量降级，绝不静默吞公式（旧引擎此处为 0×0 占位不可见）
        // 留痕为取证面（接全局 ProbeGate；R8 不剥 android.util.Log——AGP 默认规则无剥离，此行必须自带闸）
        if (ProbeGate.ON) {
            Log.d(TAG, "======== INLINE: latex=[$latex] measure FAILED → literal fallback")
        }
        append(latex)
    }
}
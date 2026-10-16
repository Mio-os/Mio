package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.mine.minechat.core.renderengine.latex.LatexInlineMeasurer
import com.mine.minechat.core.renderengine.latex.LocalLatexMeasurer
import com.mine.minechat.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.minechat.feature.chat.message.BodyBuildProbe
import com.mine.minechat.feature.chat.message.traceLargeTextMeasure
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

// 原生 HTML 行内标签私有字号（集中声明，design/claude/ui-rules.md §3.7）
private val HtmlSmallFontSize = 0.85.em
private val HtmlBigFontSize = 1.15.em
private val HtmlScriptFontSize = 0.75.em

// 屏幕级共享公式测量器通道已上提适配层（core:renderengine LocalLatexMeasurer，2026-09-19）：
// 块级公式冷绑定的同步占位（LatexFormula）也要消费，core 层够不着 feature 私有 Local。

/**
 * 行内段落（自 MarkdownText.kt 拆出，该文件破 300 硬限）：DOM 行内节点 → 单个 AnnotatedString。
 * [htmlEnabled] 开启时额外按白名单渲染原生 HTML 行内标签（font/span/u/ins/small/big/sub/sup/mark，
 * 样式解析见 [HtmlInlineStyle]）；白名单外标签一律剥壳留纯文本（永不裸奔标签原文）。
 * 关闭时保持历史行为：所有未知标签仅剥壳。
 * 图文混排提升：顶层 img（src 非空）与其它内容同段时（「![图](url)\n说明文字」软换行同段 = 整图消失的
 * 经典现场），按 img 切分成段——img 单独成块级图片（[MarkdownImageBlock]），前后行内节点各自成段。
 */
@Composable
internal fun Paragraph(
    nodes: List<Node>,
    formulas: List<String>,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    htmlEnabled: Boolean = false,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    // HTML 空白语义（#40）：块的首尾空白 trim；flushInline 的 run 已在 HtmlWhitespace.runNodes
    // 处理过 ⇒ 传 false 防双扣。文本折叠发生在 InlineParagraphText（TextNode.text()）。
    trimEdges: Boolean = true,
) {
    val rowNodes = if (trimEdges) HtmlWhitespace.trimEdges(nodes) else nodes

    // 整段 = 单一块公式占位符 → 渲染块公式（居中 + 横向滚动）
    val singleText = rowNodes.singleOrNull() as? TextNode
    if (singleText != null) {
        val blockLatex = blockMathLatex(singleText.text(), formulas)
        if (blockLatex != null) {
            MathBlock(blockLatex, modifier = modifier.fillMaxWidth())
            return
        }
    }

    val segments = rowNodes.splitByImages()
    if (segments.any { it is ParagraphSegment.Img }) {
        // 图文混排分段列：4dp（rikka InlineContent FlowRow 同档）
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            segments.forEach { segment ->
                when (segment) {
                    is ParagraphSegment.Img -> MarkdownImageBlock(segment.src, blur = blur, hazeState = hazeState)
                    is ParagraphSegment.Inline -> InlineParagraphText(segment.nodes, formulas, textAlign, htmlEnabled)
                }
            }
        }
        return
    }
    InlineParagraphText(rowNodes, formulas, textAlign, htmlEnabled, modifier)
}

/** 段落正文本体：行内节点 → 单一 AnnotatedString Text（拆出供图文混排分段复用）。 */
@Composable
private fun InlineParagraphText(
    nodes: List<Node>,
    formulas: List<String>,
    textAlign: TextAlign?,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val textStyle = LocalTextStyle.current
    // 行内公式：颜色取当前正文色（气泡内 LocalContentColor）；测量器优先取屏幕级共享实例（LRU 跨 item 回收存活），无 provider 回退段落级自建
    val contentColor = LocalContentColor.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    // 暗色守卫基准：气泡底近似取主题 surface（毛玻璃/容器色与 surface 明度差可忽略）
    val backgroundLuminance = colorScheme.surface.luminance()
    val inlineContents = remember { mutableStateMapOf<String, InlineTextContent>() }
    // TODO(debug) P1 取证（**只测量不改行为**；裁决前不动缓存）：本函数**无 remember** ⇒ 每次重组
    // 无条件重建整个 AnnotatedString（含全部 span + 行内公式占位 + DOM 递归）。实测解析层已有缓存
    // （`MarkdownParseCache` 命中遍布日志、取产物 0.0ms）而此层没有 ⇒ 它才是每次重组都付的稳定开销。
    // 故先量三数（次数 / 合计 / 最大）+ 形状（节点 / span / 行内公式），据数据再裁决优化方向。
    val buildStart = System.nanoTime()
    val annotated = buildAnnotatedString {
        nodes.forEach {
            appendInline(this, it, colorScheme, formulas, inlineContents, textStyle, htmlEnabled, backgroundLuminance, latexMeasurer, contentColor)
        }
    }
    BodyBuildProbe.record(
        nanos = System.nanoTime() - buildStart,
        nodes = nodes.size,
        spans = annotated.spanStyles.size + annotated.paragraphStyles.size,
        inlineFormulas = inlineContents.size,
    )
    if (annotated.isNotEmpty()) {
        // 对齐 MR：含行内公式的段落去掉固定 lineHeight，行高由高瘦公式自然撑开；
        // 否则 bodyLarge 默认 lineHeight=24sp 会把 ~42sp 的分式/根号夹在固定行高里上下溢出、与相邻行贴合。
        val hasInlineMath = inlineContents.isNotEmpty()
        // 大段 Text 挂测量计时（2026-10-16 巨帧取证：69K 剥壳巨段的 StaticLayout 单测耗时，BodyBuildProbe 家族）
        val measureTrace = if (annotated.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
        Text(
            text = annotated,
            style = if (hasInlineMath) textStyle.copy(lineHeight = TextUnit.Unspecified) else textStyle,
            softWrap = true,
            overflow = TextOverflow.Visible,
            inlineContent = inlineContents,
            textAlign = textAlign,
            // 不再 fillMaxWidth：段落随内容自然撑开，让用户气泡短消息窄而右对齐（满宽由气泡容器决定，见 AssistantBodyBubble）
            modifier = modifier.then(measureTrace),
        )
    }
}

private fun appendInline(
    builder: AnnotatedString.Builder,
    node: Node,
    colorScheme: ColorScheme,
    formulas: List<String>,
    inlineContents: MutableMap<String, InlineTextContent>,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer,
    contentColor: Color,
) {
    when (node) {
        // HTML 空白语义（#40 真机修正版）：换行保真——collapseText 折空白 run（\n=换行永存、
        // 2+\n 封顶 1 空行、纯空格折 1）绝不再把 \n 折成空格（text() 干的事 = #38 原 bug 复发）；
        // markdown 段内换行另有 EOL→br 管线兜底。DOM 里的 wholeText 仍逐字（守恒/导出真相）。
        is TextNode -> builder.appendMathAware(HtmlWhitespace.collapseText(node.wholeText), formulas, inlineContents, latexMeasurer, textStyle, contentColor)

        is Element -> {
            val tag = node.tagName().lowercase()
            fun children() = node.childNodes().forEach {
                appendInline(builder, it, colorScheme, formulas, inlineContents, textStyle, htmlEnabled, backgroundLuminance, latexMeasurer, contentColor)
            }

            when (tag) {
                "b", "strong" -> builder.withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { children() }

                "i", "em" -> builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { children() }

                "del", "s", "strike" -> builder.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { children() }

                "code" -> builder.withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 0.95.em,
                        color = colorScheme.primary,
                    )
                ) { builder.append(node.text()) }

                "a" -> {
                    val href = node.attr("href")
                    if (href.isNotEmpty()) {
                        builder.withLink(LinkAnnotation.Url(href)) {
                            builder.withStyle(
                                SpanStyle(color = colorScheme.primary, textDecoration = TextDecoration.Underline)
                            ) { children() }
                        }
                    } else {
                        children()
                    }
                }

                "br" -> builder.append('\n')

                // 嵌套 img（如链接内徽章图、空 src 残留）到不了块级拆分：保 alt 文本兜底，绝不静默吞节点
                "img" -> {
                    val alt = node.attr("alt")
                    if (alt.isNotBlank()) builder.append(alt)
                }

                else -> {
                    // 原生 HTML 白名单（仅 htmlEnabled）：命中 → 带样式渲染；未命中 → 剥壳留纯文本
                    val htmlStyle = if (htmlEnabled) {
                        htmlTagStyle(tag, node, colorScheme, backgroundLuminance)
                    } else {
                        null
                    }
                    if (htmlStyle != null) {
                        builder.withStyle(htmlStyle) { children() }
                    } else {
                        children()
                    }
                }
            }
        }
    }
}

/** 段落切分产物：行内节点组（[Inline]）或切出单独成块的图片（[Img]）。 */
internal sealed interface ParagraphSegment {
    data class Inline(val nodes: List<Node>) : ParagraphSegment
    data class Img(val src: String) : ParagraphSegment
}

/**
 * 按顶层 img（src 非空）把段落子节点切成渲染段（纯函数 JVM 可测）：
 * 无图段落返回单一 [ParagraphSegment.Inline]（与原整段渲染一致）；
 * 空 src 的 img 不切出（留在行内组，由 appendInline 的 img 分支保 alt 兜底）。
 */
internal fun List<Node>.splitByImages(): List<ParagraphSegment> {
    val segments = mutableListOf<ParagraphSegment>()
    val run = mutableListOf<Node>()
    forEach { node ->
        val src = (node as? Element)
            ?.takeIf { it.tagName().lowercase() == "img" }
            ?.attr("src")?.trim().orEmpty()
        if (src.isNotEmpty()) {
            if (run.isNotEmpty()) {
                segments.add(ParagraphSegment.Inline(run.toList()))
                run.clear()
            }
            segments.add(ParagraphSegment.Img(src))
        } else {
            run.add(node)
        }
    }
    if (run.isNotEmpty()) segments.add(ParagraphSegment.Inline(run.toList()))
    return segments
}

/** 原生 HTML 行内白名单标签 → SpanStyle；白名单外返回 null（降级为剥壳留文本）。 */
private fun htmlTagStyle(
    tag: String,
    node: Element,
    colorScheme: ColorScheme,
    backgroundLuminance: Float,
): SpanStyle? {
    val tagStyle = when (tag) {
        "u", "ins" -> SpanStyle(textDecoration = TextDecoration.Underline)
        "small" -> SpanStyle(fontSize = HtmlSmallFontSize)
        "big" -> SpanStyle(fontSize = HtmlBigFontSize)
        "sub" -> SpanStyle(baselineShift = BaselineShift.Subscript, fontSize = HtmlScriptFontSize)
        "sup" -> SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = HtmlScriptFontSize)
        "mark" -> SpanStyle(background = colorScheme.secondaryContainer, color = colorScheme.onSecondaryContainer)
        "font" -> HtmlInlineStyle(color = parseCssColor(node.attr("color"))).toSpanStyle(backgroundLuminance)
        // span 无固有样式，全靠下方 style 属性通道
        "span" -> SpanStyle()
        else -> return null
    }
    // 标签自带 style 属性叠加在固有样式之上（<small style="color:…"> 等非 span/font 标签同样吃样式）
    val styleAttr = node.attr("style")
    return if (styleAttr.isBlank()) {
        tagStyle
    } else {
        tagStyle.merge(parseInlineStyle(styleAttr).toSpanStyle(backgroundLuminance))
    }
}

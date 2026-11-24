package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.em
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.feature.chat.message.BodyBuildProbe
import com.mine.mio.feature.chat.message.inlineSelectionText
import com.mine.mio.feature.chat.message.LocalLiveTextSource
import com.mine.mio.feature.chat.message.traceLargeTextMeasure
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

// 原生 HTML 行内标签私有字号（集中声明，design/claude/ui-rules.md §3.7）
private val HtmlSmallFontSize = 0.85.em
private val HtmlBigFontSize = 1.15.em
private val HtmlScriptFontSize = 0.75.em

// 段落文本构建 + 组装（InlineParagraphText）。
// 组合外记忆化：键含节点序号折叠/公式表/HTML 开关/样式/配色/测量器，判等即零重建；BodyBuildProbe 计的是真实重建次数。
@Composable
internal fun InlineParagraphText(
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

    // 组合外记忆化：键 =（跨世代内容签名, HTML 开关, 样式, 配色, 测量器）。
    // 不用 remember：表格两阶段测量是两套 slotId、LazyColumn 回收滚回是新组合，产物必须提到组合之外；
    // 也不订阅每帧变化的 LocalRichNodeIndex，流式新世代下前序未变段落直接命中缓存。
    val bodyFonts = LocalBodyFonts.current
    val cacheKey = InlineCacheKey(
        contentSignature = inlineContentSignature(nodes, formulas),
        htmlEnabled = htmlEnabled,
        textStyle = textStyle,
        contentColor = contentColor,
        linkColor = colorScheme.primary,
        markBackground = colorScheme.secondaryContainer,
        markForeground = colorScheme.onSecondaryContainer,
        backgroundLuminance = backgroundLuminance,
        measurer = latexMeasurer,
        bodyFonts = bodyFonts,
    )
    val rendered = RichInlineCache.get(cacheKey) ?: buildRenderedParagraph(
        nodes = nodes,
        formulas = formulas,
        colorScheme = colorScheme,
        textStyle = textStyle,
        htmlEnabled = htmlEnabled,
        backgroundLuminance = backgroundLuminance,
        latexMeasurer = latexMeasurer,
        contentColor = contentColor,
        bodyFonts = bodyFonts,
    ).also { RichInlineCache.put(cacheKey, it) }

    if (rendered.text.isNotEmpty()) {
        // 含行内公式的段落去掉固定 lineHeight，行高由高瘦公式自然撑开（防分式/根号被固定行高夹溢）。
        // 大段 Text 挂测量计时
        val measureTrace = if (rendered.text.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
        val selection = inlineSelectionText(rendered.text)
        val source = LocalLiveTextSource.current
        Text(
            text = selection?.text ?: rendered.text,
            style = if (rendered.hasInlineMath) textStyle.copy(lineHeight = TextUnit.Unspecified) else textStyle,
            softWrap = true,
            overflow = TextOverflow.Visible,
            inlineContent = rendered.inlineContents,
            textAlign = textAlign,
            // 不再 fillMaxWidth：段落随内容自然撑开，用户/助手气泡短消息同款收窄
            //（满宽由长文换行或块级组件自身顶满；AssistantBodyBubble 2026-10-29 起不再强制满宽）
            modifier = modifier.then(measureTrace).then(selection?.modifier ?: Modifier),
            onTextLayout = { layout -> selection?.onTextLayout?.invoke(layout); source?.measuredText(layout) },
        )
    }
}

// 记忆化产物：一旦构建完成即只读（AnnotatedString / 行内占位表同代，禁止事后改写）。
private fun buildRenderedParagraph(
    nodes: List<Node>,
    formulas: List<String>,
    colorScheme: ColorScheme,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer,
    contentColor: Color,
    bodyFonts: CustomTextFonts,
): RenderedParagraph {
    val buildStart = System.nanoTime()
    // 行内公式占位表与 AnnotatedString 同源同代（构建期同步写入，之后只读）⇒ 一起入缓存，
    // 否则「文本命中、占位表重建为空」会让公式退化成 0×0 内联内容
    val inlineContents = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        nodes.forEach {
            appendInline(this, it, colorScheme, formulas, inlineContents, textStyle, htmlEnabled, backgroundLuminance, latexMeasurer, contentColor)
        }
    }
    BodyBuildProbe.record(
        nanos = System.nanoTime() - buildStart,
        nodes = nodes.size,
        spans = text.spanStyles.size + text.paragraphStyles.size,
        inlineFormulas = inlineContents.size,
    )
    return RenderedParagraph(bodyFonts.applyTo(text), inlineContents, inlineContents.isNotEmpty())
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
        // HTML 空白语义（换行保真）：collapseText 折空白 run（\n 永存、纯空格折 1），绝不再把 \n 折成空格；
        // markdown 段内换行另有 EOL→br 管线兜底；DOM 里的 wholeText 仍逐字（守恒/导出真相）。
        is org.jsoup.nodes.TextNode -> builder.appendMathAware(HtmlWhitespace.collapseText(node.wholeText), formulas, inlineContents, latexMeasurer, textStyle, contentColor)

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

// 原生 HTML 行内白名单标签 → SpanStyle；白名单外返回 null（降级为剥壳留文本）。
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

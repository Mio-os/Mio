package com.mine.mio.core.contentui.render

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mine.mio.core.contentui.rememberStablePrepared
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import com.mine.mio.core.designsystem.theme.CustomTextFonts
import com.mine.mio.core.designsystem.theme.JetBrainsMono
import com.mine.mio.core.designsystem.theme.style.mioCodeFontFamily
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.renderengine.latex.LatexInlineMeasurer
import com.mine.mio.core.renderengine.latex.LocalLatexMeasurer
import com.mine.mio.core.renderengine.latex.rememberLatexInlineMeasurer
import com.mine.mio.core.contentui.diagnostics.BodyBuildProbe
import com.mine.mio.core.contentui.document.InlineNode
import com.mine.mio.core.contentui.selection.inlineSelectionText
import com.mine.mio.core.contentui.diagnostics.traceLargeTextMeasure

// 段落文本构建 + 组装（InlineParagraphText）：直接消费 AST InlineNode，零 Jsoup DOM。
// 组合外记忆化：键含跨世代语义内容签名/HTML 开关/样式/配色/测量器，判等即零重建；BodyBuildProbe 计的是真实重建次数。
@Composable
internal fun InlineParagraphText(
    nodes: List<InlineNode>,
    textAlign: TextAlign?,
    htmlEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val bodyFonts = LocalBodyFonts.current
    val insideHeading = LocalInsideMarkdownHeading.current
    val rawTextStyle = LocalTextStyle.current
    val textStyle = if (insideHeading) rawTextStyle else bodyFonts.applyToStyle(rawTextStyle)
    // 纯单文本段（占常规段落/标题/列表项半数以上）直通 StableText，跳过环境对象分配与全局同步缓存锁。
    val singleTextNode = nodes.singleOrNull() as? InlineNode.Text
    if (singleTextNode != null) {
        val raw = singleTextNode.value
        if (raw.isNotEmpty()) {
            val cacheable = LocalCacheableContent.current || LocalInlineSignatureIndex.current?.settled(nodes) == true
            val measureTrace = if (raw.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
            val annotated = remember(raw) { AnnotatedString(raw) }
            StableText(
                text = annotated,
                style = textStyle,
                overflow = TextOverflow.Visible,
                textAlign = textAlign,
                modifier = modifier.then(measureTrace),
                fonts = bodyFonts,
                cacheable = cacheable,
            )
        }
        return
    }
    val colorScheme = MaterialTheme.styleColors.colorScheme
    val contentColor = LocalContentColor.current
    val latexMeasurer = LocalLatexMeasurer.current ?: rememberLatexInlineMeasurer()
    val contentColors = rememberMarkdownContentColors()
    val codeFontFamily = MaterialTheme.mioCodeFontFamily

    val environment = ParagraphEnvironment(
        colorScheme, textStyle, contentColor, latexMeasurer, bodyFonts, htmlEnabled, contentColors, codeFontFamily,
    )
    val signature = LocalInlineSignatureIndex.current?.get(nodes)
    val cacheable = LocalCacheableContent.current || LocalInlineSignatureIndex.current?.settled(nodes) == true
    val key = signature?.let { environment.key(nodes, it) }
    val localDraft = remember { ParagraphDraftSlot() }
    val draft = LocalInlineSignatureIndex.current?.draft(nodes) ?: localDraft
    val cachedFromStore = key?.let { RichInlineCache.get(it) }
    val cachedFromDraft = if (cachedFromStore == null) {
        key?.let { draft.prepared?.takeIf { saved -> saved.first == it }?.second }
    } else null
    if (cachedFromDraft != null && cacheable && key != null) RichInlineCache.put(key, cachedFromDraft)
    val cachedHit = cachedFromStore ?: cachedFromDraft
    val plainSingle = if (cachedHit == null) {
        (nodes.singleOrNull() as? InlineNode.Text)?.let { RenderedParagraph(AnnotatedString(it.value), emptyMap(), false) }
    } else null
    // 无行内公式的常规富样式段落（<font color>/<mark>/加粗/行内代码/链接）构造耗时 <0.4ms，首帧同步构建，
    // 消除冷进屏或正则切块后的「加载中… / 素色过渡帧」闪烁；已定稿内容放宽至 256 节点，流式在途维持 64 节点。
    val syncNodeCap = if (cacheable) 256 else 64
    val syncNoMath = if (cachedHit == null && plainSingle == null && nodes.size <= syncNodeCap && !hasInlineMath(nodes)) {
        remember(nodes, environment, cacheable, key) {
            val built = environment.build(nodes)
            val cacheKey = key ?: environment.key(nodes)
            if (cacheable) RichInlineCache.put(cacheKey, built)
            draft.prepared = cacheKey to built
            built
        }
    } else null
    // 已同步命中成品仓、纯单文本或无公式富样式段落时当帧直返（跳过 rememberStablePrepared，零 LaunchedEffect 协程）；
    // 仅含行内公式或超巨段落经统一 SWR 原语异步准备，绝不闪「加载中…」。
    val immediate = cachedHit ?: plainSingle ?: syncNoMath
    val rendered = immediate ?: rememberStablePrepared<RenderedParagraph>(
        ownerKey = Unit,
        nodes, environment, cacheable,
        dispatcher = MarkdownDispatcher,
        syncGet = { null },
        prepare = {
            val preparedKey = key ?: environment.key(nodes)
            prepareParagraph(preparedKey, draft, cacheable) { environment.build(nodes) }
        },
    )
    if (rendered == null) {
        Text(androidx.compose.ui.res.stringResource(com.mine.mio.core.contentui.R.string.content_loading), modifier, style = textStyle)
        return
    }

    if (rendered.text.isNotEmpty()) {
        val measureTrace = if (rendered.text.length > 4096) Modifier.traceLargeTextMeasure() else Modifier
        StableText(
            text = rendered.text,
            style = if (rendered.hasInlineMath) textStyle.copy(lineHeight = TextUnit.Unspecified) else textStyle,
            overflow = TextOverflow.Visible,
            inlineContent = rendered.inlineContents,
            textAlign = textAlign,
            modifier = modifier.then(measureTrace),
            fonts = bodyFonts,
            cacheable = cacheable,
        )
    }
}

internal fun buildRenderedParagraph(
    nodes: List<InlineNode>,
    colorScheme: ColorScheme,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer?,
    contentColor: Color,
    contentColors: MarkdownContentColors = defaultMarkdownContentColors(colorScheme),
    codeFontFamily: FontFamily = JetBrainsMono,
): RenderedParagraph {
    val probeOn = com.mine.mio.core.model.log.ProbeGate.uiPerfOn
    val buildStart = if (probeOn) System.nanoTime() else 0L
    (nodes.singleOrNull() as? InlineNode.Text)?.let {
        if (probeOn) BodyBuildProbe.record(System.nanoTime() - buildStart, 1, 0, 0)
        return RenderedParagraph(AnnotatedString(it.value), emptyMap(), false)
    }
    val inlineContents = mutableMapOf<String, InlineTextContent>()
    val text = buildAnnotatedString {
        nodes.forEach {
            appendInlineNode(
                this, it, colorScheme, inlineContents, textStyle, htmlEnabled,
                backgroundLuminance, latexMeasurer, contentColor, contentColors, codeFontFamily,
            )
        }
    }
    if (probeOn) {
        BodyBuildProbe.record(
            nanos = System.nanoTime() - buildStart,
            nodes = nodes.size,
            spans = text.spanStyles.size + text.paragraphStyles.size,
            inlineFormulas = inlineContents.size,
        )
    }
    return RenderedParagraph(text, inlineContents, inlineContents.isNotEmpty())
}

private fun appendInlineNode(
    builder: AnnotatedString.Builder,
    node: InlineNode,
    colorScheme: ColorScheme,
    inlineContents: MutableMap<String, InlineTextContent>,
    textStyle: TextStyle,
    htmlEnabled: Boolean,
    backgroundLuminance: Float,
    latexMeasurer: LatexInlineMeasurer?,
    contentColor: Color,
    contentColors: MarkdownContentColors,
    codeFontFamily: FontFamily,
) {
    fun appendAll(children: List<InlineNode>) {
        for (child in children) {
            appendInlineNode(
                builder, child, colorScheme, inlineContents, textStyle, htmlEnabled,
                backgroundLuminance, latexMeasurer, contentColor, contentColors, codeFontFamily,
            )
        }
    }

    when (node) {
        is InlineNode.Text -> builder.append(node.value)
        is InlineNode.LineBreak -> builder.append('\n')
        is InlineNode.Strong -> {
            val baseWeight = textStyle.fontWeight?.weight ?: FontWeight.Normal.weight
            val strongWeight = FontWeight((baseWeight + 200).coerceIn(FontWeight.SemiBold.weight, FontWeight.Black.weight))
            builder.withStyle(SpanStyle(fontWeight = strongWeight)) { appendAll(node.children) }
        }
        is InlineNode.Emphasis -> builder.withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { appendAll(node.children) }
        is InlineNode.Strikethrough -> builder.withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { appendAll(node.children) }
        is InlineNode.CodeSpan -> builder.withStyle(
            SpanStyle(
                fontFamily = codeFontFamily,
                fontSize = 0.95.em,
                color = contentColors.inlineCode,
                background = contentColors.inlineCodeBackground,
            ),
        ) { builder.append(node.code) }
        is InlineNode.Link -> {
            val safeHref = sanitizeMarkdownLinkHref(node.href)
            if (safeHref != null) {
                builder.withLink(LinkAnnotation.Url(safeHref)) {
                    builder.withStyle(
                        SpanStyle(color = contentColors.link, textDecoration = TextDecoration.Underline),
                    ) { appendAll(node.children) }
                }
            } else {
                appendAll(node.children)
            }
        }
        is InlineNode.InlineMath -> latexMeasurer?.let {
            builder.appendMathInline(node.latex, inlineContents, it, textStyle, contentColor)
        } ?: builder.append(node.latex)
        // 嵌套 img（如链接内徽章图）到不了块级拆分：保 alt 文本兜底，绝不静默吞节点
        is InlineNode.InlineImage -> if (node.alt.isNotBlank()) builder.append(node.alt)
        is InlineNode.StyledSpan -> {
            if (htmlEnabled && !node.style.isEmpty) {
                builder.withStyle(node.style.toComposeSpanStyle(colorScheme, backgroundLuminance, codeFontFamily)) {
                    appendAll(node.children)
                }
            } else {
                appendAll(node.children)
            }
        }
    }
}

private val ALLOWED_MARKDOWN_LINK_SCHEMES = setOf("http", "https", "mailto")

// 仅放行安全外部协议（http/https/mailto）；相对路径（如 README.md）与危险协议（javascript:/file:/data:）降级为纯文本，防止点击崩溃或注入。
internal fun sanitizeMarkdownLinkHref(rawHref: String): String? {
    val trimmed = rawHref.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) return null
    val colon = trimmed.indexOf(':')
    if (colon <= 0) return null
    val scheme = trimmed.substring(0, colon).lowercase()
    if (scheme !in ALLOWED_MARKDOWN_LINK_SCHEMES) return null
    return when (scheme) {
        "http", "https" -> {
            if (!trimmed.regionMatches(colon, "://", 0, 3)) return null
            val afterScheme = trimmed.substring(colon + 3)
            val authorityEnd = afterScheme.indexOfAny(charArrayOf('/', '?', '#')).let {
                if (it < 0) afterScheme.length else it
            }
            val authority = afterScheme.substring(0, authorityEnd)
            if (authority.isEmpty() || authority.any(Char::isWhitespace)) return null
            val host = authority.substringAfterLast('@').let { hp ->
                if (hp.startsWith("[")) hp.substringBefore(']') + "]" else hp.substringBefore(':')
            }
            if (host.isBlank() || host == "[]") null else trimmed
        }
        "mailto" -> {
            val rest = trimmed.substring(colon + 1).trim()
            if (rest.isEmpty() || rest.startsWith("//")) null else trimmed
        }
        else -> null
    }
}

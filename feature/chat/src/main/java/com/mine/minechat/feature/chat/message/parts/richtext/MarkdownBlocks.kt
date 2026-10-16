package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

/**
 * 块级渲染实现（自 MarkdownText.kt 拆出，该文件破 300 硬限）：
 * 标题 / 列表 / 引用 / 块级单图检测（原生 HTML 块容器拆 MarkdownHtmlContainer.kt）。
 * 分派入口见 MarkdownText.kt 的 MarkdownBlock；代码块提取 + 富内容路由住 MarkdownCodeBlocks.kt。
 */

// 消歧义：主色内边距/分隔线尺寸（仅本文件使用）
private val BlockQuoteBarWidth = 3.dp
private val BlockQuoteContentInset = 12.dp
private val ListItemLevelInset = 12.dp

// 列表项内可独立成块的标签（段落/代码块/引用/分割线/标题/details 折叠），其余按行内并入段落渲染；
// 容器分派全集 HtmlDispatchBlockTags 也以此为基（见 MarkdownHtmlContainer.kt）
internal val ListBlockTags = setOf("p", "pre", "blockquote", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "details")

/**
 * 块级元素处理（MarkdownBlock 的 Element 分支本体）：单图检测 → 块级 style 继承 → 标签分派。
 * htmlEnabled 时元素自身 style 的视觉属性（颜色/粗斜/装饰/字号，见 [blockSpanStyle]）经
 * ProvideTextStyle 成为整棵子树的默认样式——ST 卡常以 div/p 包整段文字写 color，
 * 此前分派不读块级 style，颜色全被忽略渲染成默认色。
 */
@Composable
internal fun MarkdownTagBlock(
    node: Element,
    formulas: List<String>,
    blur: Boolean,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    // 块级单图：整块只有一张图（无其它文本/块内容）→ 渲染成「外框同代码块」的图片块
    val imageSrc = node.singleBlockImageSrc()
    if (imageSrc != null) {
        MarkdownImageBlock(src = imageSrc, blur = blur, hazeState = hazeState)
        return
    }
    val blockStyle = if (htmlEnabled) node.blockSpanStyle(MaterialTheme.colorScheme.surface.luminance()) else null
    if (blockStyle != null) {
        ProvideTextStyle(LocalTextStyle.current.merge(blockStyle)) {
            TagDispatch(node, formulas, blur, hazeState, htmlEnabled)
        }
    } else {
        TagDispatch(node, formulas, blur, hazeState, htmlEnabled)
    }
}

/** 标签级分派：标题/列表/代码块/引用/分隔线/表格/center/div 家族容器，其余按段落。 */
@Composable
private fun TagDispatch(
    node: Element,
    formulas: List<String>,
    blur: Boolean,
    hazeState: HazeState?,
    htmlEnabled: Boolean,
) {
    when (node.tagName().lowercase()) {
        "h1", "h2", "h3", "h4", "h5", "h6" -> MarkdownHeading(node, formulas, htmlEnabled)
        "ul", "ol" -> MarkdownList(
            node, formulas,
            ordered = node.tagName().lowercase() == "ol",
            blur = blur, hazeState = hazeState, htmlEnabled = htmlEnabled,
        )
        "pre" -> MarkdownCodeBlockElement(node, blur, hazeState)
        "blockquote" -> MarkdownBlockquote(node, formulas, blur, hazeState, htmlEnabled)
        // hr 素线（rikkahub Divider 同款）：呼吸位由根/容器 spacedBy(12dp) 供给
        "hr" -> HorizontalDivider(
            modifier = Modifier,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
            thickness = 0.5.dp,
        )
        "table" -> MarkdownTable(node, formulas)
        // 原生 HTML 折叠块：htmlEnabled 时渲染折叠卡（MarkdownDetails.kt），否则历史行为剥壳留纯文本
        "details" -> if (htmlEnabled) {
            MarkdownDetailsBlock(node, formulas, blur, hazeState)
        } else {
            Paragraph(node.childNodes(), formulas, blur = blur, hazeState = hazeState)
        }
        "center" -> if (htmlEnabled) {
            Paragraph(node.childNodes(), formulas, Modifier.fillMaxWidth(), TextAlign.Center, htmlEnabled = true, blur = blur, hazeState = hazeState)
        } else {
            Paragraph(node.childNodes(), formulas, blur = blur, hazeState = hazeState)
        }
        // 原生 HTML 块容器：htmlEnabled 时递归渲染子块，否则按段落剥壳（历史行为）
        in HtmlContainerTags -> if (htmlEnabled) {
            HtmlBlockContainer(node, formulas, blur, hazeState)
        } else {
            Paragraph(node.childNodes(), formulas, blur = blur, hazeState = hazeState)
        }
        // p / 及其它块元素：按段落渲染其行内子节点；htmlEnabled 时自身 style 的 text-align 生效。
        // 未知自定义包裹标签（catsay/character…）含块级子元素时改走容器分派——否则 details 等嵌套
        // 块级标签被整体行内化、剥壳成平文本（catsay>details 折叠卡失效的根因）；纯行内内容仍走
        // Paragraph 且不加 fillMaxWidth，短消息窄右对齐气泡排版不受影响（MarkdownInline.kt 同款考量）
        else -> if (htmlEnabled && node.hasBlockChildren()) {
            HtmlBlockContainer(node, formulas, blur, hazeState)
        } else {
            val align = if (htmlEnabled) node.styleTextAlign() else null
            if (align != null) {
                Paragraph(node.childNodes(), formulas, Modifier.fillMaxWidth(), align, htmlEnabled = true, blur = blur, hazeState = hazeState)
            } else {
                Paragraph(node.childNodes(), formulas, htmlEnabled = htmlEnabled, blur = blur, hazeState = hazeState)
            }
        }
    }
}

@Composable
internal fun MarkdownHeading(element: Element, formulas: List<String>, htmlEnabled: Boolean = false) {
    val level = element.tagName().removePrefix("h").toIntOrNull() ?: 1
    val headingStyle = when (level) {
        1 -> MaterialTheme.typography.headlineSmall
        2 -> MaterialTheme.typography.titleLarge
        3 -> MaterialTheme.typography.titleMedium
        4 -> MaterialTheme.typography.titleSmall
        else -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold)
    }
    val vertical = when (level) {
        1 -> 12.dp; 2 -> 10.dp; 3 -> 8.dp; else -> 6.dp
    }
    val align = if (htmlEnabled) element.styleTextAlign() else null
    val modifier = if (align != null) {
        Modifier.fillMaxWidth().padding(vertical = vertical)
    } else {
        Modifier.padding(vertical = vertical)
    }
    // merge 而非替换：标题字号/字重照常生效，外层块级 style 继承的颜色（如 h3 自带 color）不再被抹掉
    ProvideTextStyle(LocalTextStyle.current.merge(headingStyle)) {
        Paragraph(
            element.childNodes(), formulas,
            modifier = modifier, textAlign = align, htmlEnabled = htmlEnabled,
        )
    }
}

@Composable
internal fun MarkdownList(
    element: Element,
    formulas: List<String>,
    ordered: Boolean,
    level: Int = 0,
    blur: Boolean = false,
    hazeState: HazeState? = null,
    htmlEnabled: Boolean = false,
) {
    // rikkahub 列表两档：松散列表（项间空行 ⇒ GFM 把项内容包 <p>）= blockSpacing(12dp)，
    // 紧凑列表 = 12/3 = 4dp；项内子块用同一档（同 rikkahub 的 spacing 参数下传）
    val items = element.children().filter { it.tagName().lowercase() == "li" }
    val tight = items.none { li -> li.children().any { it.tagName().lowercase() == "p" } }
    val itemSpacing = if (tight) 4.dp else 12.dp
    Column(
        modifier = Modifier.padding(start = (level * ListItemLevelInset.value).dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(itemSpacing),
    ) {
        var index = 1
        element.children().forEach { item ->
            if (item.tagName().lowercase() != "li") return@forEach
            val bullet = if (ordered) "${index++}. " else "• "
            Row(modifier = Modifier.padding(vertical = 1.dp)) {
                Text(
                    text = bullet,
                    color = MaterialTheme.colorScheme.primary,
                    style = LocalTextStyle.current,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(itemSpacing)) {
                    // 列表项内容分派：块级元素（含代码块）走 MarkdownBlock，行内元素并入 Paragraph，嵌套列表递归
                    // HTML 空白语义（#40）：纯空白 run 整段丢弃；run 边缘 trim（HtmlWhitespace.runNodes）；
                    // Paragraph 侧 trimEdges 关闭防双扣
                    var inlineRun = mutableListOf<Node>()
                    @Composable
                    fun flushInline() {
                        if (inlineRun.isNotEmpty()) {
                            val run = HtmlWhitespace.runNodes(inlineRun)
                            if (run.isNotEmpty()) {
                                Paragraph(
                                    run, formulas, htmlEnabled = htmlEnabled, blur = blur, hazeState = hazeState,
                                    trimEdges = false,
                                )
                            }
                            inlineRun = mutableListOf()
                        }
                    }
                    item.childNodes().forEach { child ->
                        when (child) {
                            is Element -> {
                                val tag = child.tagName().lowercase()
                                when (tag) {
                                    "ul", "ol" -> {
                                        flushInline()
                                        MarkdownList(
                                            child, formulas,
                                            ordered = tag == "ol", level = level + 1,
                                            blur = blur, hazeState = hazeState, htmlEnabled = htmlEnabled,
                                        )
                                    }
                                    in ListBlockTags -> {
                                        flushInline()
                                        MarkdownBlock(child, formulas, blur, hazeState, htmlEnabled)
                                    }
                                    else -> inlineRun.add(child)
                                }
                            }
                            else -> inlineRun.add(child)
                        }
                    }
                    flushInline()
                }
            }
        }
    }
}

// ---- 代码块提取 + 富内容路由 → MarkdownCodeBlocks.kt（2026-10-11 拆出守 300 硬门） ----

@Composable
internal fun MarkdownBlockquote(
    element: Element,
    formulas: List<String>,
    blur: Boolean,
    hazeState: HazeState?,
    htmlEnabled: Boolean = false,
) {
    val colorScheme = MaterialTheme.colorScheme
    ProvideTextStyle(LocalTextStyle.current.copy(fontStyle = FontStyle.Italic, color = colorScheme.onSurfaceVariant)) {
        // 块距走样式（#40，rikkahub QuoteBlock 同款 12dp）——空白字符不再供给行距
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawWithContent {
                    drawRect(
                        color = colorScheme.onSurfaceVariant.copy(alpha = 0.3f),
                        size = Size(BlockQuoteBarWidth.toPx(), size.height),
                    )
                    drawContent()
                }
                .padding(start = BlockQuoteContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            element.childNodes().forEach { MarkdownBlock(it, formulas, blur, hazeState, htmlEnabled) }
        }
    }
}

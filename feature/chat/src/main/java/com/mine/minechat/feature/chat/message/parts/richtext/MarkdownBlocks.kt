package com.mine.minechat.feature.chat.message.parts.richtext

import android.util.Log
import com.mine.minechat.feature.chat.BuildConfig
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
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichBlockOrdinals
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentContext
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.LocalRichContentCoordinator
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichBlockId
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentBlockCard
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichContentRoute
import com.mine.minechat.feature.chat.message.parts.richtext.richcontent.RichRoute
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

/**
 * 块级渲染实现（自 MarkdownText.kt 拆出，该文件破 300 硬限）：
 * 标题 / 列表 / 代码块提取 / 引用 / 块级单图检测（原生 HTML 块容器拆 MarkdownHtmlContainer.kt）。
 * 分派入口见 MarkdownText.kt 的 MarkdownBlock。
 */

private const val TAG = "MineChatMarkdown"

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
        // hr 的行距由源换行符供给（台账 #33 问题三：块间距全靠 br 记账，样式不得再垫 vertical padding）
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
    Column(modifier = Modifier.padding(start = (level * ListItemLevelInset.value).dp, top = 2.dp, bottom = 2.dp)) {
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
                Column(modifier = Modifier.weight(1f)) {
                    // 列表项内容分派：块级元素（含代码块）走 MarkdownBlock，行内元素并入 Paragraph，嵌套列表递归
                    var inlineRun = mutableListOf<Node>()
                    @Composable
                    fun flushInline() {
                        if (inlineRun.isNotEmpty()) {
                            Paragraph(inlineRun, formulas, htmlEnabled = htmlEnabled, blur = blur, hazeState = hazeState)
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

// ---- 代码块（提取 language + code 后交给 MarkdownCodeBlock） ----

@Composable
internal fun MarkdownCodeBlockElement(element: Element, blur: Boolean, hazeState: HazeState?) {
    val codeElement = element.selectFirst("code")
    val language = codeElement?.classNames()
        ?.find { it.startsWith("language-") }
        ?.removePrefix("language-")
        ?: "plaintext"
    val code = codeElement?.wholeText()?.trimEnd('\n') ?: element.wholeText().trimEnd('\n')
    // ===== 日志埋点：抓「围栏 info → language/code 提取」对比用 =====
    // 只留一行摘要：旧版每次解析 dump 整个 <pre> 的 outerHtml + 全文代码（流式期每 delta 一次），
    // KB 级字符串拼接 + logcat IO 本身就是账单（同 MarkdownMath.parseMarkdown 的处理）
    // release 侧整段移除（BuildConfig.DEBUG 常量折叠）
    if (BuildConfig.DEBUG) {
        Log.d(TAG, "codeBlock: language=[$language], code=${code.length} chars")
    }
    // ===== 富内容路由（方案 §3.2）：html/htm → B 类③、mermaid → A 类③、其余照旧源码卡 =====
    // 前置门 = 消息语境（开关+块标识）+ 协调器 + 块序号；任一缺位 = 历史行为零改动。M1 净/脏两支同走 ③（② 归 M2）。
    val richContext = LocalRichContentContext.current
    val coordinator = LocalRichContentCoordinator.current
    val ordinal = LocalRichBlockOrdinals.current?.get(element)
    val route = if (richContext != null && coordinator != null)
        RichContentRoute.decide(language, richContext.mermaidEnabled, richContext.richHtmlEnabled)
    else RichRoute.PlainCode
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
        ) {
            element.childNodes().forEach { MarkdownBlock(it, formulas, blur, hazeState, htmlEnabled) }
        }
    }
}

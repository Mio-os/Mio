package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.chrisbanes.haze.HazeState
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

/**
 * 原生 HTML 块容器（自 MarkdownBlocks.kt 拆出守 300 硬限）：
 * div/section 家族容器渲染 + 分派判定用的块级标签全集 + 未知标签兜底判定。
 */

// 原生 HTML 块级容器标签（htmlEnabled 时按容器渲染，见 HtmlBlockContainer；其余块标签走各自分支）
internal val HtmlContainerTags = setOf(
    "div", "section", "article", "main", "aside", "header", "footer", "figure", "figcaption",
)

// 可独立成块的标签全集：容器混排分派与未知标签兜底判定（[hasBlockChildren]）共用
internal val HtmlDispatchBlockTags = ListBlockTags + HtmlContainerTags + setOf("center", "ul", "ol", "table")

/**
 * 未知自定义标签兜底判定（方案 A）：含块级子元素 → 须改走 [HtmlBlockContainer] 容器分派，
 * 不能整体行内化——否则 details 等嵌套块级标签会被 appendInline 剥壳成平文本
 * （`<catsay><details>…` 折叠卡不出的根因）。纯函数 JVM 可测。
 */
internal fun Element.hasBlockChildren(): Boolean =
    children().any { it.tagName().lowercase() in HtmlDispatchBlockTags }

/**
 * 原生 HTML 块容器（div/section/… 及含块级子元素的自定义标签）：含块级子元素时行内节点并段、
 * 块级子元素逐个递归分派；否则整体按一个段落渲染。style 的 text-align（center/right）两条路径都生效。
 */
@Composable
internal fun HtmlBlockContainer(element: Element, formulas: List<String>, blur: Boolean, hazeState: HazeState?) {
    val align = element.styleTextAlign()
    if (element.hasBlockChildren()) {
        // 容器内块距 = rikkahub Container 同款（子块 MarkdownBlocks 默认 12dp）——
        // #40：空白字符不再供给行距，卡内块间呼吸位由这档承担
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // 行内 run 合并（同 MarkdownList.flushInline 模式）：混排内容里的 span/文本保持同段流动，不逐节点拆行
            // HTML 空白语义（#40）：纯空白 run 整段丢弃（块间换行/缩进=排版噪音）；run 边缘 trim；
            // 行内折叠由 TextNode.text() 完成、br 永生。Paragraph 侧 trimEdges 关闭防双扣
            var inlineRun = mutableListOf<Node>()
            @Composable
            fun flushInline() {
                if (inlineRun.isNotEmpty()) {
                    val run = HtmlWhitespace.runNodes(inlineRun)
                    if (run.isNotEmpty()) {
                        Paragraph(
                            run, formulas, Modifier.fillMaxWidth(), align, htmlEnabled = true, blur = blur, hazeState = hazeState,
                            trimEdges = false,
                        )
                    }
                    inlineRun = mutableListOf()
                }
            }
            element.childNodes().forEach { child ->
                if (child is Element && child.tagName().lowercase() in HtmlDispatchBlockTags) {
                    flushInline()
                    MarkdownBlock(child, formulas, blur, hazeState, htmlEnabled = true)
                } else {
                    inlineRun.add(child)
                }
            }
            flushInline()
        }
    } else {
        Paragraph(element.childNodes(), formulas, Modifier.fillMaxWidth(), align, htmlEnabled = true, blur = blur, hazeState = hazeState)
    }
}

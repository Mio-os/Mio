package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * ② 原生 HTML 子集渲染的**纯数据树**（台账 T9，方案 §3.5 / D13）。
 *
 * 设计动机：jsoup DOM → Compose 的翻译必须** JVM 可测**（树形状断言零 UI），故拆两半——
 * 本文件 = 与 UI 无关的数据模型；[RichHtmlRenderer] = 翻译器（纯函数）；[RichHtmlContent] =
 * 树 → Compose（薄壳渲染）。M2 T10 的 mini CSS 子集在**翻译期**落到这棵树的样式字段上，
 * 模型面（块结构）不变。
 *
 * 块级子集（§3.5「div/p/section/ul/table → Column」的结构面）：
 *  - [Container] = 透明容器（div/section/article/header/footer…及一切未知标签——剥壳保内容，
 *    白名单外标签**不丢内容**，与正文清洗器「丢壳不丢字」同一纪律）；
 *  - [Paragraph] / [TextBlock] / [Heading] / [ListBlock] / [Divider] / [Preformatted] /
 *    [Quote] / [Table]。
 *
 * 行内子集 = 既有正文行内白名单口径（[MarkdownInline] 家族）：b/strong/i/em/u/ins/s/del/
 * strike/code/a/mark/font[color]/small/big/sub/sup/br；span 透明（style 属性通道 = T10）。
 * 媒体（img/video…）与脚本永不进 ②（活性检测判「脏」→ ③），模型里防御性跳过。
 *
 * @param RichTextRun 文本运行段 = 文本 + **扁平**样式（嵌套标签的效果在翻译期累并，
 *   如 `<b><i>x</i></b>` → 单 run bold+italic——免去树形行内嵌套的渲染复杂度）。
 */
internal sealed interface RichHtmlBlock {

    /** 透明容器（结构无语义，T10 起可带 CSS 盒子/文本样式与按压态）。 */
    data class Container(
        val children: List<RichHtmlBlock>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** 段落（p/dt/dd/figcaption/caption/流离 li）。 */
    data class Paragraph(
        val runs: List<RichTextRun>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** body 直下裸文本（非块标签包裹的行内文本）。 */
    data class TextBlock(
        val runs: List<RichTextRun>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** 标题 h1–h6（[level] 钉 1..6）。 */
    data class Heading(
        val level: Int,
        val runs: List<RichTextRun>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** 列表（[ordered] = ol）。T9 简化：li 内容行内化（嵌套列表/块结构降级为文本，保内容不保结构）。 */
    data class ListBlock(
        val ordered: Boolean,
        val items: List<List<RichTextRun>>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** 水平分割线 hr。 */
    data object Divider : RichHtmlBlock

    /** 预排版 pre：[text] 逐字保留（空白不归一）；[code] = 含 code 子元素。 */
    data class Preformatted(val text: String, val code: Boolean) : RichHtmlBlock

    /** 引用块 blockquote（视觉 = 起始竖线 + 内缩，内部仍是完整块树）。 */
    data class Quote(
        val children: List<RichHtmlBlock>,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /**
     * 视图态折叠块 details（T10，D14）：[summary] 标题行行内内容（无 summary = 空串）、
     * [children] 折叠体块树、[open] = 源码 `open` 属性（真展开态由组合层 remember 维护）。
     */
    data class Details(
        val summary: List<RichTextRun>,
        val children: List<RichHtmlBlock>,
        val open: Boolean,
        val css: RichCssBlockStyle? = null,
    ) : RichHtmlBlock

    /** 表格 table：行 × 单元格（单元格内容 = 行内 runs；无边框/宽度——CSS 面 = T10）。 */
    data class Table(val rows: List<Row>) : RichHtmlBlock {
        /** [header] = 行属 thead 或含 th 单元格（渲染加粗）。 */
        data class Row(val cells: List<List<RichTextRun>>, val header: Boolean)
    }
}

/** 文本运行段：文本 + 扁平样式（嵌套效果翻译期累并）。 */
internal data class RichTextRun(
    val text: String,
    val style: RichHtmlStyle = RichHtmlStyle(),
)

/**
 * 行内样式子集：标签固有样式（T9）+ **style 属性文本子集**（T10：color/background-color/
 * font-size/font-weight/font-style/text-decoration，经 [MiniCss] 解析后并入——span 透明通道开闸）。
 */
internal data class RichHtmlStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    /** mark 高亮（渲染 = secondaryContainer 底）。 */
    val mark: Boolean = false,
    /** font[color] 或 style 属性 color 原始串（渲染端才解析 + 暗色修正——模型零 Compose 依赖）。 */
    val color: String? = null,
    /** style 属性 background-color 原始串（渲染端才解析；行内渐变 = 悬崖丢弃）。 */
    val background: String? = null,
    /** style 属性 font-size（em 倍率，乘法语义）。 */
    val fontSizeEm: Float? = null,
    /** a[href] 原样（点击策略后置 T10/T11；模型只记不动作）。 */
    val link: String? = null,
    val size: RichHtmlSize = RichHtmlSize.Normal,
)

/** 行内字号/基线档（small/big/sub/sup；渲染端映射 em 倍率 + BaselineShift）。 */
internal enum class RichHtmlSize { Small, Normal, Big, Sub, Sup }

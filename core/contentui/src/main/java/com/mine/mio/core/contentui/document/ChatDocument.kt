package com.mine.mio.core.contentui.document


// 纯 Kotlin 不可变语义文档模型（零 Android / Compose / Jsoup / ASTNode 依赖）：
// 普通 Markdown AST 直出与受控 HTML 上下文适配层输出同一套模型。

enum class BaselineKind { SUBSCRIPT, SUPERSCRIPT }

enum class TextAlignKind { START, CENTER, END, JUSTIFY }

data class InlineStyleSpec(
    val colorArgb: Long? = null,
    val backgroundArgb: Long? = null,
    val fontWeightBold: Boolean? = null,
    val fontStyleItalic: Boolean? = null,
    val underline: Boolean = false,
    val lineThrough: Boolean = false,
    val fontSizeEm: Float? = null,
    val baselineShift: BaselineKind? = null,
    val fontFamilyMonospace: Boolean = false,
    val markHighlight: Boolean = false,
) {
    val isEmpty: Boolean
        get() = colorArgb == null && backgroundArgb == null && fontWeightBold == null &&
            fontStyleItalic == null && !underline && !lineThrough && fontSizeEm == null &&
            baselineShift == null && !fontFamilyMonospace && !markHighlight
}

sealed interface InlineNode {
    data class Text(
        val value: String,
        val s2Span: SourceSpan = SourceSpan.EMPTY,
        val sourceRelation: SpanRelation = SpanRelation.IDENTITY,
    ) : InlineNode
    data class LineBreak(val hard: Boolean = false) : InlineNode
    data class Strong(val children: List<InlineNode>) : InlineNode
    data class Emphasis(val children: List<InlineNode>) : InlineNode
    data class Strikethrough(val children: List<InlineNode>) : InlineNode
    data class CodeSpan(val code: String, val s2Span: SourceSpan = SourceSpan.EMPTY) : InlineNode
    data class Link(val href: String, val children: List<InlineNode>) : InlineNode
    data class InlineMath(val latex: String, val formulaIndex: Int, val s2Span: SourceSpan = SourceSpan.EMPTY) : InlineNode
    data class InlineImage(val src: String, val alt: String) : InlineNode
    data class StyledSpan(val style: InlineStyleSpec, val children: List<InlineNode>) : InlineNode
}

data class TableCellModel(
    val inlines: List<InlineNode>,
    val align: TextAlignKind? = null,
    val isHeader: Boolean = false,
)

data class TableRowModel(
    val cells: List<TableCellModel>,
    val isHeader: Boolean = false,
)

data class ListItemModel(
    val blockId: String,
    val ordinal: Int?,
    val blocks: List<DocumentBlock>,
    val s1Span: SourceSpan,
)

// 块级语义节点：blockId 为稳定逻辑块槽身份（不含可变 blockKind 或内容哈希）；
// blockDependencyRevision 仅在本块语义依赖真正改变时更新，供独立资源提交键校验（无关尾增不失效前序块）。
sealed interface DocumentBlock {
    val blockId: String
    val s1Span: SourceSpan
    val blockDependencyRevision: Long

    data class Paragraph(
        override val blockId: String,
        val inlines: List<InlineNode>,
        val textAlign: TextAlignKind? = null,
        val style: InlineStyleSpec? = null,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class Heading(
        override val blockId: String,
        val level: Int,
        val inlines: List<InlineNode>,
        val textAlign: TextAlignKind? = null,
        val style: InlineStyleSpec? = null,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    // 代码块永远持有完整 code 原文（不存 50 行预览截断串）；rawCode 保留围栏尾部换行，codeOrdinal 为全文档唯一序号（覆盖嵌套列表/引用/折叠卡）。
    data class CodeFence(
        override val blockId: String,
        val language: String,
        val code: String,
        val closed: Boolean = true,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
        val rawCode: String = code,
        val codeOrdinal: Int = 0,
        val codeS2Span: SourceSpan = SourceSpan.EMPTY,
    ) : DocumentBlock

    data class ListBlock(
        override val blockId: String,
        val ordered: Boolean,
        val startNumber: Int = 1,
        val tight: Boolean = true,
        val items: List<ListItemModel>,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class Blockquote(
        override val blockId: String,
        val children: List<DocumentBlock>,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class Table(
        override val blockId: String,
        val alignments: List<TextAlignKind?>,
        val rows: List<TableRowModel>,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class ThematicBreak(
        override val blockId: String,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class MathBlock(
        override val blockId: String,
        val latex: String,
        val formulaIndex: Int,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
        val s2Span: SourceSpan = SourceSpan.EMPTY,
    ) : DocumentBlock

    data class ImageBlock(
        override val blockId: String,
        val src: String,
        val alt: String = "",
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class SvgBlock(
        override val blockId: String,
        val svgXml: String,
        val widthDp: Float = 0f,
        val heightDp: Float = 0f,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class Details(
        override val blockId: String,
        val summary: List<InlineNode>,
        val children: List<DocumentBlock>,
        val openByDefault: Boolean = false,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock

    data class StyledContainer(
        override val blockId: String,
        val tagName: String,
        val style: InlineStyleSpec? = null,
        val textAlign: TextAlignKind? = null,
        val children: List<DocumentBlock>,
        override val s1Span: SourceSpan = SourceSpan.EMPTY,
        override val blockDependencyRevision: Long = 0L,
    ) : DocumentBlock
}

// 规范化链接定义条目（来自 AST 递归收集，用于 v1 完整定义表语义比对）。
data class LinkDefinition(
    val normalizedLabel: String,
    val destination: String,
    val title: String? = null,
)

// 单条正文 part 的不可变语义文档产物（跨消费者安全共享）。
data class ChatDocument(
    val id: DocumentId,
    val stamp: SourceStamp,
    val options: DisplayOptions,
    val s1Source: String,
    val blocks: List<DocumentBlock>,
    val formulas: List<String> = emptyList(),
    val linkDefinitions: Map<String, LinkDefinition> = emptyMap(),
    val sourceMap: MarkdownSourceMap = MarkdownSourceMap.identity(s1Source.length),
)

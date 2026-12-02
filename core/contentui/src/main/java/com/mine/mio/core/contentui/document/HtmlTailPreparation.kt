package com.mine.mio.core.contentui.document

import org.intellij.markdown.parser.LinkMap

/** Only explicitly balanced block children are frozen; HTML repair and source maps stay canonical. */
internal class HtmlTailPreparation private constructor(
    private val header: String,
    private var frozenEnd: Int,
) {
    private var scanned = frozenEnd
    private var tagStart = -1
    private var quote = '\u0000'
    private val stack = ArrayList<String>()
    private var frozen = emptyList<DocumentBlock>()

    fun append(old: DocumentBlock.StyledContainer, previous: ChatDocument, source: String, stamp: SourceStamp,
        links: Map<String, LinkMap.LinkInfo>): ActiveTailPreparation.Result? {
        val closedEnd = scan(source) ?: return null
        val from = frozenEnd
        val fragment = source.substring(from)
        if ('$' in fragment || '\\' in fragment || fragment.contains("<style", true) || fragment.contains("<script", true)) return null
        val parsed = parse(header + fragment, previous, stamp, links) ?: return null
        val s2From = previous.sourceMap.s1ToS2.mapForward(SourceSpan(from, from)).span.start
        val shifted = shiftBlocksSpans(parsed.first.children, 0, s2From - header.length)
        val children = frozen + shifted.mapIndexed { index, block ->
            val prior = old.children.getOrNull(frozen.size + index)
            val revision = if (prior != null && sameSemanticContent(prior, block)) prior.blockDependencyRevision else stamp.revision
            val kind = if (block.blockId.substringAfterLast(':').startsWith('p')) 'p' else 'e'
            val targetId = prior?.blockId ?: "${old.blockId}:$kind${frozen.size + index}"
            rebaseBlockIdentity(block, block.blockId, targetId, revision)
        }
        if (closedEnd > from) {
            val completed = parse(header + source.substring(from, closedEnd), previous, stamp, links) ?: return null
            // The closed prefix has no half tag and therefore no repair edits or length change.
            if (completed.second.s1ToS2.edits.isNotEmpty()) return null
            frozen = children.take(frozen.size + completed.first.children.size)
            frozenEnd = closedEnd
        }
        val prefixEdits = previous.sourceMap.s1ToS2.edits.filter { it.from.end <= from }
        val tailEdits = parsed.second.s1ToS2.edits.map { it.shifted(from - header.length, s2From - header.length) }
        val map = PiecewiseIntervalMap(prefixEdits + tailEdits, source.length, s2From + parsed.second.s2Text.length - header.length)
        val end = from + parsed.first.s1Span.end - header.length
        return ActiveTailPreparation.Result(old.copy(children = children, s1Span = SourceSpan(old.s1Span.start, end),
            blockDependencyRevision = stamp.revision), (header.length + fragment.length) * 2, map)
    }

    private fun parse(fragment: String, previous: ChatDocument, stamp: SourceStamp,
        links: Map<String, LinkMap.LinkInfo>): Pair<DocumentBlock.StyledContainer, PreprocessedMarkdown>? {
        val prep = preprocessMarkdownForAst(fragment, previous.options.latexEnabled, stamp.completionMode)
        if (prep.formulas.isNotEmpty()) return null
        val root = parser.buildMarkdownTreeFromString(prep.s2Text)
        val blocks = buildBlocksFromAst(root, prep.s2Text, LinkMap(HashMap<CharSequence, LinkMap.LinkInfo>(links)),
            previous.formulas, previous.options, prep.s1ToS2, "html-active", stamp.revision)
        return (blocks.singleOrNull() as? DocumentBlock.StyledContainer)?.let { it to prep }
    }

    private fun scan(source: String): Int? {
        var safe = frozenEnd
        while (scanned < source.length) {
            val index = scanned++
            val ch = source[index]
            if (tagStart < 0) { if (ch == '<') tagStart = index; continue }
            if (quote != '\u0000') { if (ch == quote) quote = '\u0000'; continue }
            if (ch == '\'' || ch == '"') { quote = ch; continue }
            if (ch != '>') continue
            val tag = source.substring(tagStart + 1, index).trim()
            tagStart = -1
            if (tag.startsWith('!') || tag.startsWith('?')) return null
            val closing = tag.startsWith('/')
            val name = tag.removePrefix("/").takeWhile { it.isLetterOrDigit() }.lowercase()
            if (name.isEmpty() || name in setOf("style", "script", "pre", "textarea", "svg")) return null
            if (closing) {
                if (stack.lastOrNull() != name) return null // Includes the outer root closing: canonical settlement.
                stack.removeAt(stack.lastIndex)
                if (stack.isEmpty() && name in BlockChildren) safe = scanned
            } else if (!tag.endsWith('/') && name !in VoidElements) stack += name
        }
        return safe
    }

    companion object {
        private val BlockChildren = setOf("p", "div", "section", "article", "blockquote", "ul", "ol", "table", "details",
            "h1", "h2", "h3", "h4", "h5", "h6")
        private val VoidElements = setOf("br", "hr", "img", "input", "wbr", "source", "area", "base", "col", "embed", "link", "meta", "param", "track")
        fun seed(block: DocumentBlock.StyledContainer, document: ChatDocument): HtmlTailPreparation? {
            val raw = document.s1Source.substring(block.s1Span.start)
            val end = raw.indexOf('>')
            if (!document.options.htmlEnabled || end < 0 || !raw.startsWith("<${block.tagName}", true) ||
                '$' in raw || '\\' in raw || raw.contains("<style", true) || raw.contains("<script", true)) return null
            return HtmlTailPreparation(raw.substring(0, end + 1), block.s1Span.start + end + 1)
        }
    }
}

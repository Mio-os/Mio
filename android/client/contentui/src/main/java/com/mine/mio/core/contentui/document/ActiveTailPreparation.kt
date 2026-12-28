package com.mine.mio.core.contentui.document

import com.mine.mio.core.model.MonotonicTextStamps
import org.intellij.markdown.parser.LinkMap

/** Specialized append states complement the canonical parser. Ambiguous syntax returns to that parser. */
internal class ActiveTailPreparation {
    data class Result(val block: DocumentBlock, val preparedChars: Int, val s1ToS2: PiecewiseIntervalMap? = null)
    private var seeded: DocumentBlock? = null
    private var seededStamp: SourceStamp? = null
    private var kind: Seed? = null
    private sealed interface Seed {
        class Code(
            val marker: String,
            val contentStart: Int,
            val chainId: Long = MonotonicTextStamps.nextChainId(),
            var version: Long = 0L,
        ) : Seed
        class Table(val header: String, var frozenEnd: Int, val rows: ArrayList<TableRowModel>) : Seed
        data object Plain : Seed
        data object FlatList : Seed
        class Html(val preparation: HtmlTailPreparation) : Seed
    }

    fun append(previous: ChatDocument, source: String, stamp: SourceStamp,
        links: Map<String, LinkMap.LinkInfo>): Result? {
        val old = previous.blocks.lastOrNull() ?: return null
        if (seeded !== old || seededStamp != previous.stamp) {
            seeded = old
            seededStamp = previous.stamp
            kind = seed(old, previous)
        }
        val state = kind ?: return null
        val added = source.substring(previous.s1Source.length)
        val mapped = previous.sourceMap.s1ToS2
        if (state !is Seed.Html && mapped.edits.lastOrNull()?.let { it.from.end > old.s1Span.start } == true) return null
        val delta = mapped.toLength - mapped.fromLength
        val result = when (state) {
            is Seed.Code -> appendCode(old as DocumentBlock.CodeFence, state, previous.s1Source, source, stamp, delta)
            Seed.Plain -> appendPlain(old as DocumentBlock.Paragraph, added, source, stamp, delta)
            is Seed.Table -> appendTable(old as DocumentBlock.Table, state, previous, source, stamp, links, delta)
            Seed.FlatList -> appendList(old as DocumentBlock.ListBlock, previous, source, stamp, links, delta)
            is Seed.Html -> state.preparation.append(old as DocumentBlock.StyledContainer, previous, source, stamp, links)
        }
        if (result != null) { seeded = result.block; seededStamp = stamp }
        return result
    }

    private fun seed(block: DocumentBlock, document: ChatDocument): Seed? {
        val source = document.s1Source
        val raw = source.substring(block.s1Span.start)
        return when (block) {
            is DocumentBlock.CodeFence -> {
                val headerEnd = raw.indexOf('\n')
                val header = raw.substringBefore('\n')
                val marker = header.takeWhile { it == '`' || it == '~' }
                if (block.closed || marker.length < 3 || headerEnd < 0 || '\r' in raw ||
                    block.codeS2Span.isEmpty || raw[0] !in "`~") null
                else Seed.Code(marker, block.s1Span.start + headerEnd + 1).also {
                    MonotonicTextStamps.record(block.code, it.chainId, it.version)
                }
            }
            is DocumentBlock.Paragraph -> if (block.inlines.size == 1 && block.inlines[0] is InlineNode.Text &&
                (block.inlines[0] as InlineNode.Text).value == raw && raw.all(::plainChar) && !autolinkPrefix(raw) &&
                !raw.startsWith('#')) Seed.Plain else null
            is DocumentBlock.Table -> {
                val first = raw.indexOf('\n')
                val second = if (first >= 0) raw.indexOf('\n', first + 1) else -1
                if (second < 0 || '\r' in raw || forbidden(raw)) null
                else Seed.Table(raw.substring(0, second + 1), block.s1Span.start + second + 1, ArrayList(block.rows.take(1)))
            }
            is DocumentBlock.ListBlock -> if (block.tight && !forbidden(raw) && '\r' !in raw &&
                block.items.all { flatItem(it) } &&
                raw.lineSequence().filter { it.isNotEmpty() }.all { listMarker(it, block.ordered) != null || partialMarker(it, block.ordered) }) Seed.FlatList else null
            is DocumentBlock.StyledContainer -> HtmlTailPreparation.seed(block, document)?.let { Seed.Html(it) }
            else -> null
        }
    }

    private fun appendCode(old: DocumentBlock.CodeFence, state: Seed.Code, previous: String, source: String,
        stamp: SourceStamp, delta: Int): Result? {
        val from = previous.lastIndexOf('\n').let { if (it < state.contentStart) state.contentStart else it + 1 }
        val affected = source.substring(from)
        if ('\r' in affected || affected.lineSequence().any {
                val line = it.trimStart(' ')
                val indent = it.length - line.length
                indent <= 3 && line.takeWhile { ch -> ch == state.marker[0] }.length >= state.marker.length
            }) return null
        val raw = source.substring(state.contentStart)
        val code = raw.trimEnd('\n')
        MonotonicTextStamps.record(code, state.chainId, ++state.version)
        return Result(old.copy(code = code, rawCode = raw, s1Span = SourceSpan(old.s1Span.start, source.length),
            codeS2Span = SourceSpan(state.contentStart + delta, source.length - raw.takeLastWhile { it == '\n' }.length + delta),
            blockDependencyRevision = stamp.revision), source.length - previous.length)
    }

    private fun appendPlain(old: DocumentBlock.Paragraph, added: String, source: String, stamp: SourceStamp, delta: Int): Result? {
        if (!added.all(::plainChar)) return null
        if (autolinkPrefix(old.inlines.let { (it.single() as InlineNode.Text).value.takeLast(16) } + added)) return null
        val text = source.substring(old.s1Span.start)
        return Result(old.copy(inlines = listOf(InlineNode.Text(text, SourceSpan(old.s1Span.start + delta, source.length + delta))),
            s1Span = SourceSpan(old.s1Span.start, source.length), blockDependencyRevision = stamp.revision), added.length)
    }

    private fun appendTable(old: DocumentBlock.Table, seed: Seed.Table, previous: ChatDocument, source: String,
        stamp: SourceStamp, links: Map<String, LinkMap.LinkInfo>, delta: Int): Result? {
        val from = seed.frozenEnd
        val fragment = source.substring(from)
        if (forbidden(fragment) || fragment.lineSequence().any { it.isNotEmpty() && !it.trimStart().startsWith('|') }) return null
        if (fragment.contains("\n\n")) return null
        val parsed = parse(seed.header + fragment, previous, stamp, links) as? DocumentBlock.Table ?: return null
        fun shifted(rows: List<TableRowModel>) = rows.drop(1).map { row -> row.copy(cells = row.cells.map { cell ->
            cell.copy(inlines = shiftInlinesSpans(cell.inlines, from + delta - seed.header.length))
        }) }
        val body = shifted(parsed.rows)
        val rows = ArrayList<TableRowModel>(seed.rows.size + body.size).apply {
            addAll(seed.rows)
            addAll(body)
        }
        val closedEnd = fragment.lastIndexOf('\n') + 1
        if (closedEnd > 0) {
            val closed = parse(seed.header + fragment.substring(0, closedEnd), previous, stamp, links) as? DocumentBlock.Table ?: return null
            seed.rows.addAll(shifted(closed.rows))
            seed.frozenEnd = from + closedEnd
        }
        val blockEnd = from + (parsed.s1Span.end - seed.header.length).coerceAtLeast(0)
        return Result(old.copy(rows = rows, s1Span = SourceSpan(old.s1Span.start, blockEnd),
            blockDependencyRevision = stamp.revision), seed.header.length * 2 + fragment.length + closedEnd)
    }

    private fun appendList(old: DocumentBlock.ListBlock, previous: ChatDocument, source: String, stamp: SourceStamp,
        links: Map<String, LinkMap.LinkInfo>, delta: Int): Result? {
        val last = old.items.lastOrNull() ?: return null
        val from = last.s1Span.start
        val fragment = source.substring(from)
        if (forbidden(fragment) || '\r' in fragment || fragment.contains("\n\n") ||
            fragment.lineSequence().filter { it.isNotEmpty() }.any { listMarker(it, old.ordered) == null && !partialMarker(it, old.ordered) }) return null
        val parsed = parse(fragment, previous, stamp, links) as? DocumentBlock.ListBlock ?: return null
        if (parsed.ordered != old.ordered || parsed.items.any { !flatItem(it) }) return null
        val shifted = shiftBlocksSpans(listOf(parsed), from, from + delta).single() as DocumentBlock.ListBlock
        val count = old.items.size - 1
        val items = ArrayList<ListItemModel>(count + shifted.items.size).apply {
            if (count > 0) addAll(old.items.subList(0, count))
            shifted.items.forEachIndexed { index, item ->
                val id = "${old.blockId}:li${count + index}"
                add(item.copy(blockId = id, ordinal = if (old.ordered) old.startNumber + count + index else null,
                    blocks = item.blocks.mapIndexed { childIndex, child ->
                        (child as DocumentBlock.Paragraph).copy(blockId = "$id:b$childIndex")
                    }))
            }
        }
        return Result(old.copy(items = items,
            s1Span = SourceSpan(old.s1Span.start, shifted.s1Span.end), blockDependencyRevision = stamp.revision), fragment.length)
    }

    private fun parse(fragment: String, previous: ChatDocument, stamp: SourceStamp,
        links: Map<String, LinkMap.LinkInfo>): DocumentBlock? {
        val prep = preprocessMarkdownForAst(fragment, previous.options.latexEnabled, stamp.completionMode)
        if (prep.formulas.isNotEmpty() || prep.s1ToS2.edits.isNotEmpty()) return null
        val root = parser.buildMarkdownTreeFromString(prep.s2Text)
        return buildBlocksFromAst(root, prep.s2Text, LinkMap(HashMap<CharSequence, LinkMap.LinkInfo>(links)),
            previous.formulas, previous.options, prep.s1ToS2, "active", stamp.revision).singleOrNull()
    }

    private fun plainChar(ch: Char): Boolean = ch !in "\r\n\\`*_~[]<>&$@"
    private fun autolinkPrefix(text: String): Boolean = text.contains("www.", true) || text.contains("http:", true) || text.contains("https:", true)
    private fun flatItem(item: ListItemModel): Boolean = item.blocks.size <= 1 && item.blocks.all { it is DocumentBlock.Paragraph }
    private fun forbidden(text: String): Boolean = text.any { it in "$\\<>&" } || "]:" in text
    private fun listMarker(line: String, ordered: Boolean): String? {
        val token = line.substringBefore(' ')
        return token.takeIf { line.length > token.length && if (ordered)
            token.length > 1 && token.last() in ".)" && token.dropLast(1).all(Char::isDigit)
        else token in listOf("-", "*", "+") }
    }
    private fun partialMarker(line: String, ordered: Boolean): Boolean = if (ordered)
        line.all(Char::isDigit) || (line.length > 1 && line.last() in ".)" && line.dropLast(1).all(Char::isDigit))
        else line in listOf("-", "*", "+")
}

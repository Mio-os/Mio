package com.mine.mio.core.contentui.document

import com.mine.mio.core.contentui.document.holdTrailingHalfTag
import com.mine.mio.core.contentui.document.parser
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.accept
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.ast.visitors.RecursiveVisitor
import org.intellij.markdown.parser.LinkMap

// AST-first 增量编译器 v2：
// - 普通 Markdown 走 AST 直出，零 HTML 生成/Jsoup 往返；HTML 上下文走唯一 HtmlContextAdapter；
// - 流式纯追加维护冻结前缀切点（StablePrefixSnapshot），仅对活动尾段执行预处理、AST 解析与块构建（O(tail)）；
// - 尾段出现新增链接引用定义或未匹配闭合 raw 标签时自动整篇回算，并通过槽位对账保住既有块身份与依赖版本。
internal class ChatDocumentCompiler {

    private data class SessionState(
        val s1: String,
        val options: DisplayOptions,
        val mode: CompletionMode,
        val doc: ChatDocument,
        val stablePrefix: StablePrefixSnapshot,
    )

    private var session: SessionState? = null
    private val activeTail = ActiveTailPreparation()

    internal var lastCompileStats: CompileStats = CompileStats()
        private set

    fun compile(
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
        s0ToS1: PiecewiseIntervalMap = PiecewiseIntervalMap.identity(s1Source.length),
    ): ChatDocument {
        val prev = session
        // 1) 同源同选项复用（含 STREAMING_REPAIR → TERMINAL 无暂扣半标签的零重编转正）
        if (prev != null &&
            (prev.s1 === s1Source || (prev.s1.length == s1Source.length && prev.s1 == s1Source)) &&
            prev.options == options &&
            prev.doc.id == id &&
            (prev.mode == stamp.completionMode ||
                (prev.mode == CompletionMode.STREAMING_REPAIR &&
                    stamp.completionMode == CompletionMode.TERMINAL &&
                    holdTrailingHalfTag(s1Source) == s1Source))
        ) {
            val promoted = prev.doc.copy(stamp = stamp)
            session = prev.copy(mode = stamp.completionMode, doc = promoted)
            lastCompileStats = CompileStats(0, fullRecompile = false, frozenBlockCount = prev.stablePrefix.blocks.size)
            return promoted
        }

        // 2) 非 Markdown 模式 → 纯段落模型
        if (!options.markdownEnabled) {
            val block = if (s1Source.isEmpty()) emptyList() else listOf(
                DocumentBlock.Paragraph(
                    blockId = "p0",
                    inlines = listOf(InlineNode.Text(s1Source, SourceSpan(0, s1Source.length))),
                    s1Span = SourceSpan(0, s1Source.length),
                    blockDependencyRevision = stamp.revision,
                ),
            )
            val idMap = PiecewiseIntervalMap.identity(s1Source.length)
            val doc = ChatDocument(id, stamp, options, s1Source, block, sourceMap = MarkdownSourceMap(s0ToS1, idMap, idMap))
            session = SessionState(s1Source, options, stamp.completionMode, doc, StablePrefixSnapshot())
            lastCompileStats = CompileStats(s1Source.length, fullRecompile = true, frozenBlockCount = 0)
            return doc
        }

        // 2.5) 纯追加单次判定（上游已证单调追加时 O(1)，否则至多扫描一次 startsWith）
        val isMonotonicAppend = prev != null &&
            prev.options == options &&
            prev.doc.id == id &&
            s1Source.length >= prev.s1.length &&
            ((stamp.monotonicAppendVerified && stamp.chainEpoch == prev.doc.stamp.chainEpoch) ||
                s1Source.startsWith(prev.s1))

        if (isMonotonicAppend &&
            prev!!.doc.linkDefinitions.keys.all { it in prev.stablePrefix.linkInfos }
        ) {
            activeTail.append(prev.doc, s1Source, stamp, prev.stablePrefix.linkInfos)?.let { prepared ->
                val oldBlocks = prev.doc.blocks
                val blocks = ArrayList<DocumentBlock>(oldBlocks.size.coerceAtLeast(1)).apply {
                    if (oldBlocks.size > 1) addAll(oldBlocks.subList(0, oldBlocks.size - 1))
                    add(prepared.block)
                }
                val oldMap = prev.doc.sourceMap.s1ToS2
                val s1ToS2 = prepared.s1ToS2 ?: PiecewiseIntervalMap(oldMap.edits, s1Source.length,
                    oldMap.toLength + s1Source.length - prev.s1.length)
                val s2Length = s1ToS2.toLength
                val map = MarkdownSourceMap.lazy(s0ToS1, s1ToS2) {
                    buildS2ToS3Map(blocks, s2Length)
                }
                val doc = prev.doc.copy(stamp = stamp, s1Source = s1Source, blocks = blocks, sourceMap = map)
                session = prev.copy(s1 = s1Source, mode = stamp.completionMode, doc = doc)
                lastCompileStats = CompileStats(prepared.preparedChars, false, prev.stablePrefix.blocks.size)
                return doc
            }
        }

        // 3) 尝试 O(tail) 增量尾段编译：仅在存在冻结前缀且本次为纯追加时进入
        if (isMonotonicAppend &&
            !prev!!.stablePrefix.isEmpty &&
            s1Source.length >= prev.stablePrefix.s1CutOffset
        ) {
            tryIncrementalTailCompile(prev, id, stamp, options, s1Source, s0ToS1)?.let { return it }
        }

        // 4) 全篇规范编译（首次、非追加编辑、配置变化、或尾段触发全局回算）
        return compileFull(prev, id, stamp, options, s1Source, s0ToS1)
    }

    private fun tryIncrementalTailCompile(
        prev: SessionState,
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
        s0ToS1: PiecewiseIntervalMap,
    ): ChatDocument? {
        val prefix = prev.stablePrefix
        val tailS1 = s1Source.substring(prefix.s1CutOffset)
        if (hasUnmatchedClosingRawTag(tailS1)) return null

        val tailPrep = preprocessMarkdownForAst(
            s1 = tailS1,
            latexEnabled = options.latexEnabled,
            completionMode = stamp.completionMode,
            formulaIndexOffset = prefix.formulas.size,
        )
        val tailRoot = parser.buildMarkdownTreeFromString(tailPrep.s2Text)
        val (tailLinkInfos, tailLinkDefs) = collectNormalizedLinkTable(tailRoot, tailPrep.s2Text)

        // 全局回算条件：尾段出现前缀中尚未定义的新链接引用定义（可能回溯解析前文 [ref]）
        if (tailLinkInfos.keys.any { it !in prefix.linkInfos }) return null

        val linkMap = LinkMap(HashMap<CharSequence, LinkMap.LinkInfo>(prefix.linkInfos))
        val allFormulas = if (tailPrep.formulas.isEmpty()) {
            prefix.formulas
        } else {
            ArrayList<String>(prefix.formulas.size + tailPrep.formulas.size).apply {
                addAll(prefix.formulas)
                addAll(tailPrep.formulas)
            }
        }
        val rawTailBlocks = buildBlocksFromAst(
            parent = tailRoot,
            s2 = tailPrep.s2Text,
            linkMap = linkMap,
            formulas = allFormulas,
            options = options,
            sourceMap = tailPrep.s1ToS2,
            slotPrefix = "doc",
            depRevision = stamp.revision,
            startSlotOrdinal = prefix.topSlotOrdinal,
        )
        val shiftedTail = shiftBlocksSpans(rawTailBlocks, prefix.s1CutOffset, prefix.s2CutOffset)
        val prevTail = if (prefix.blocks.size <= prev.doc.blocks.size) {
            prev.doc.blocks.subList(prefix.blocks.size, prev.doc.blocks.size)
        } else {
            emptyList()
        }
        val reconciledTail = reconcileStableBlockSlots(prevTail, shiftedTail)
        val numberedTail = assignDocumentCodeOrdinals(reconciledTail, startOrdinal = prefix.codeCount)

        val blocks = ArrayList<DocumentBlock>(prefix.blocks.size + numberedTail.size).apply {
            addAll(prefix.blocks)
            addAll(numberedTail)
        }
        val combinedS1ToS2 = combinePrefixAndTailMap(prefix.s1ToS2Edits, prefix.s1CutOffset, prefix.s2CutOffset, tailPrep.s1ToS2)
        val totalS2Length = prefix.s2CutOffset + tailPrep.s2Text.length
        val sourceMap = MarkdownSourceMap.lazy(
            s0ToS1 = s0ToS1,
            s1ToS2 = combinedS1ToS2,
        ) {
            buildS2ToS3Map(blocks, totalS2Length)
        }
        val nextPrefix = advanceStablePrefix(
            prefix = prefix,
            tailS1 = tailS1,
            tailPrep = tailPrep,
            tailRoot = tailRoot,
            tailBlocks = numberedTail,
            tailLinkInfos = tailLinkInfos,
            tailLinkDefs = tailLinkDefs,
            options = options,
        )
        val doc = ChatDocument(
            id = id,
            stamp = stamp,
            options = options,
            s1Source = s1Source,
            blocks = blocks,
            formulas = allFormulas,
            linkDefinitions = prefix.linkDefinitions,
            sourceMap = sourceMap,
        )
        session = SessionState(s1Source, options, stamp.completionMode, doc, nextPrefix)
        lastCompileStats = CompileStats(
            parsedChars = tailS1.length,
            fullRecompile = false,
            frozenBlockCount = nextPrefix.blocks.size,
        )
        return doc
    }

    private fun compileFull(
        prev: SessionState?,
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
        s0ToS1: PiecewiseIntervalMap,
    ): ChatDocument {
        val prep = preprocessMarkdownForAst(s1Source, options.latexEnabled, stamp.completionMode)
        val root = parser.buildMarkdownTreeFromString(prep.s2Text)
        val (linkInfos, linkDefs) = collectNormalizedLinkTable(root, prep.s2Text)
        val linkMap = LinkMap(HashMap<CharSequence, LinkMap.LinkInfo>(linkInfos))

        val fresh = buildBlocksFromAst(
            parent = root,
            s2 = prep.s2Text,
            linkMap = linkMap,
            formulas = prep.formulas,
            options = options,
            sourceMap = prep.s1ToS2,
            slotPrefix = "doc",
            depRevision = stamp.revision,
        )
        val reconciled = reconcileStableBlockSlots(prev?.doc?.blocks, fresh)
        val blocks = assignDocumentCodeOrdinals(reconciled)

        val s2Len = prep.s2Text.length
        val sourceMap = MarkdownSourceMap.lazy(
            s0ToS1 = s0ToS1,
            s1ToS2 = prep.s1ToS2,
        ) {
            buildS2ToS3Map(blocks, s2Len)
        }
        val stablePrefix = advanceStablePrefix(
            prefix = StablePrefixSnapshot(),
            tailS1 = s1Source,
            tailPrep = prep,
            tailRoot = root,
            tailBlocks = blocks,
            tailLinkInfos = linkInfos,
            tailLinkDefs = linkDefs,
            options = options,
        )
        val doc = ChatDocument(
            id = id,
            stamp = stamp,
            options = options,
            s1Source = s1Source,
            blocks = blocks,
            formulas = prep.formulas,
            linkDefinitions = linkDefs,
            sourceMap = sourceMap,
        )
        session = SessionState(s1Source, options, stamp.completionMode, doc, stablePrefix)
        lastCompileStats = CompileStats(
            parsedChars = s1Source.length,
            fullRecompile = true,
            frozenBlockCount = stablePrefix.blocks.size,
        )
        return doc
    }

    // 完整/尾段编译后递归对账既有 blockId 与 blockDependencyRevision（含嵌套引用/列表/折叠卡/容器子块），
    // 内容未变的顶层与嵌套块一律保留旧依赖版本，防止整篇重编令未变代码块/图表重复重算。
    private fun reconcileStableBlockSlots(
        previous: List<DocumentBlock>?,
        fresh: List<DocumentBlock>,
    ): List<DocumentBlock> {
        if (fresh.isEmpty()) return fresh
        if (previous.isNullOrEmpty()) return ensureUniqueSiblingBlockIds(fresh)
        val usedOldIds = HashSet<String>(previous.size)
        val byStart = HashMap<Int, java.util.ArrayDeque<DocumentBlock>>()
        previous.forEach { byStart.getOrPut(it.s1Span.start) { java.util.ArrayDeque() }.add(it) }
        val reconciled = fresh.mapIndexed { idx, block ->
            val candidates = byStart[block.s1Span.start]
            while (candidates?.peekFirst()?.blockId in usedOldIds) candidates?.removeFirst()
            val matched = candidates?.pollFirst() ?: previous.getOrNull(idx)?.takeIf { it.blockId !in usedOldIds }
            if (matched != null) {
                usedOldIds += matched.blockId
                val reconciled = reconcileContainerChildren(matched, block)
                val unchanged = sameSemanticContent(matched, reconciled)
                val keepRev = if (unchanged) matched.blockDependencyRevision else reconciled.blockDependencyRevision
                if (matched.blockId == reconciled.blockId && keepRev == reconciled.blockDependencyRevision) {
                    reconciled
                } else {
                    withBlockIdentity(reconciled, matched.blockId, keepRev).let {
                        if (it == matched) matched else it
                    }
                }
            } else block
        }
        return ensureUniqueSiblingBlockIds(reconciled)
    }

    private fun reconcileContainerChildren(matched: DocumentBlock, fresh: DocumentBlock): DocumentBlock = when {
        matched is DocumentBlock.Blockquote && fresh is DocumentBlock.Blockquote ->
            fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.Details && fresh is DocumentBlock.Details ->
            fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.StyledContainer && fresh is DocumentBlock.StyledContainer ->
            fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.ListBlock && fresh is DocumentBlock.ListBlock -> {
            val used = HashSet<String>(matched.items.size)
            fresh.copy(items = fresh.items.mapIndexed { idx, item ->
                val old = matched.items.firstOrNull { it.blockId !in used && it.s1Span.start == item.s1Span.start }
                    ?: matched.items.getOrNull(idx)?.takeIf { it.blockId !in used }
                if (old != null) {
                    used += old.blockId
                    item.copy(blockId = old.blockId, blocks = reconcileStableBlockSlots(old.blocks, item.blocks))
                } else item
            })
        }
        else -> fresh
    }

    companion object {
        fun compileCold(
            id: DocumentId,
            stamp: SourceStamp,
            options: DisplayOptions,
            s1Source: String,
        ): ChatDocument = ChatDocumentCompiler().compile(id, stamp, options, s1Source)
    }
}

// 入口不变量：确保同级块列表中绝不出现重复 blockId（流式仅对活动尾段 O(tail) 执行，冷编译一次执行），
// 下游渲染产物可直接信任 blockId 唯一性，无需全表 HashMap 复查。
internal fun ensureUniqueSiblingBlockIds(blocks: List<DocumentBlock>): List<DocumentBlock> {
    if (blocks.size <= 1) return blocks
    val seen = HashMap<String, Int>(blocks.size * 2)
    var mutated = false
    val out = ArrayList<DocumentBlock>(blocks.size)
    for (block in blocks) {
        val base = block.blockId
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        if (count == 1) {
            out.add(block)
        } else {
            mutated = true
            var candidate = "$base#$count"
            var seq = count
            while (seen.containsKey(candidate)) {
                candidate = "$base#${++seq}"
            }
            seen[candidate] = 1
            out.add(withBlockIdentity(block, candidate, block.blockDependencyRevision))
        }
    }
    return if (mutated) out else blocks
}

private fun collectNormalizedLinkTable(
    root: ASTNode,
    text: CharSequence,
): Pair<Map<String, LinkMap.LinkInfo>, Map<String, LinkDefinition>> {
    val infos = LinkedHashMap<String, LinkMap.LinkInfo>()
    val defs = LinkedHashMap<String, LinkDefinition>()
    root.accept(object : RecursiveVisitor() {
        override fun visitNode(node: ASTNode) {
            if (node.type == MarkdownElementTypes.LINK_DEFINITION) {
                val labelNode = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_LABEL } ?: return
                val norm = LinkMap.normalizeLabel(labelNode.getTextInNode(text)).toString()
                if (!infos.containsKey(norm)) {
                    val info = LinkMap.LinkInfo.create(node, text)
                    infos[norm] = info
                    defs[norm] = LinkDefinition(norm, info.destination.toString(), info.title?.toString())
                }
            } else {
                super.visitNode(node)
            }
        }
    })
    return infos to defs
}

internal fun withBlockIdentity(block: DocumentBlock, id: String, rev: Long): DocumentBlock = when (block) {
    is DocumentBlock.Paragraph -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Heading -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.CodeFence -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ListBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Blockquote -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Table -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ThematicBreak -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.MathBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ImageBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.SvgBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Details -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.StyledContainer -> block.copy(blockId = id, blockDependencyRevision = rev)
}

// 递归将子树所有节点的临时前缀（如 html-active:...）换算为规范前缀，杜绝深层子块在流式→规范切换时 key 重建。
internal fun rebaseBlockIdentity(
    block: DocumentBlock,
    oldPrefix: String,
    newPrefix: String,
    rev: Long,
): DocumentBlock {
    fun rebaseId(id: String): String = when {
        id == oldPrefix -> newPrefix
        id.startsWith("$oldPrefix:") -> newPrefix + id.substring(oldPrefix.length)
        else -> id
    }
    val nextId = rebaseId(block.blockId)
    return when (block) {
        is DocumentBlock.Blockquote -> block.copy(
            blockId = nextId,
            children = block.children.map { rebaseBlockIdentity(it, oldPrefix, newPrefix, rev) },
            blockDependencyRevision = rev,
        )
        is DocumentBlock.Details -> block.copy(
            blockId = nextId,
            children = block.children.map { rebaseBlockIdentity(it, oldPrefix, newPrefix, rev) },
            blockDependencyRevision = rev,
        )
        is DocumentBlock.StyledContainer -> block.copy(
            blockId = nextId,
            children = block.children.map { rebaseBlockIdentity(it, oldPrefix, newPrefix, rev) },
            blockDependencyRevision = rev,
        )
        is DocumentBlock.ListBlock -> block.copy(
            blockId = nextId,
            items = block.items.map { item ->
                item.copy(
                    blockId = rebaseId(item.blockId),
                    blocks = item.blocks.map { rebaseBlockIdentity(it, oldPrefix, newPrefix, rev) },
                )
            },
            blockDependencyRevision = rev,
        )
        else -> withBlockIdentity(block, nextId, rev)
    }
}

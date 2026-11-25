package com.mine.mio.feature.chat.message.document

import com.mine.mio.feature.chat.message.parts.richtext.parser
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.accept
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.ast.visitors.RecursiveVisitor
import org.intellij.markdown.parser.LinkMap

// AST-first 增量编译器 v1（Step 3-A）：
// - 普通 Markdown 走 AST 直出，零 HTML 生成/Jsoup 往返；HTML 上下文走唯一 HtmlContextAdapter；
// - 完整 LinkMap 由 AST 递归收集（支持引用块/列表内定义、首个定义生效、标签归一化）；
// - v1 仅优化可证明安全的「纯追加安全前缀复用」（LinkMap 语义不变 + 前缀块严格在追加边界之前 + 不跨未闭合 HTML 容器）；
// - 非追加编辑、配置变化、LinkMap 变化或 TERMINAL 终态一律完整规范编译，并通过源区间映射保持既有稳定块槽 ID。
internal class ChatDocumentCompiler {

    private data class SessionState(
        val s1: String,
        val options: DisplayOptions,
        val mode: CompletionMode,
        val doc: ChatDocument,
        val topAstRanges: List<SourceSpan>,
    )

    private var session: SessionState? = null

    fun compile(
        id: DocumentId,
        stamp: SourceStamp,
        options: DisplayOptions,
        s1Source: String,
        s0ToS1: PiecewiseIntervalMap = PiecewiseIntervalMap.identity(s1Source.length),
    ): ChatDocument {
        val prev = session
        // 1) 同源同选项同修复模式 → 直接复用不可变文档（零重复编译）
        if (prev != null &&
            prev.s1 == s1Source &&
            prev.options == options &&
            prev.mode == stamp.completionMode &&
            prev.doc.id == id
        ) {
            return prev.doc.copy(stamp = stamp)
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
            val doc = ChatDocument(id, stamp, options, s1Source, block, sourceMap = MarkdownSourceMap(s0ToS1, PiecewiseIntervalMap.identity(s1Source.length), PiecewiseIntervalMap.identity(s1Source.length)))
            session = SessionState(s1Source, options, stamp.completionMode, doc, emptyList())
            return doc
        }

        val prep = preprocessMarkdownForAst(s1Source, options.latexEnabled, stamp.completionMode)
        val root = parser.buildMarkdownTreeFromString(prep.s2Text)
        val linkMap = LinkMap.buildLinkMap(root, prep.s2Text)
        val linkDefs = collectNormalizedLinkDefs(root, prep.s2Text)
        val topRanges = collectTopBlockRanges(root)

        // 3) 判定是否可走 v1 安全前缀复用（仅 STREAMING_REPAIR 纯追加 + LinkMap 不变 + 选项不变 + 无 HTML 块）
        val canReusePrefix = prev != null &&
            stamp.completionMode == CompletionMode.STREAMING_REPAIR &&
            prev.mode == CompletionMode.STREAMING_REPAIR &&
            prev.options == options &&
            prev.doc.id == id &&
            s1Source.startsWith(prev.s1) &&
            linkDefs == prev.doc.linkDefinitions &&
            prep.formulas.size >= prev.doc.formulas.size &&
            prev.doc.formulas.indices.all { prep.formulas[it] == prev.doc.formulas[it] } &&
            !hasAnyTopHtmlBlock(root)

        val rawBlocks = if (canReusePrefix) {
            compileWithSafePrefixReuse(prev, root, prep, linkMap, options, stamp.revision)
        } else {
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
            reconcileStableBlockSlots(prev?.doc?.blocks, fresh)
        }
        val blocks = assignDocumentCodeOrdinals(rawBlocks)

        val sourceMap = MarkdownSourceMap(
            s0ToS1 = s0ToS1,
            s1ToS2 = prep.s1ToS2,
            s2ToS3 = buildS2ToS3Map(blocks, prep.s2Text.length),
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
        session = SessionState(s1Source, options, stamp.completionMode, doc, topRanges)
        return doc
    }

    // 安全前缀复用：仅复用严格结束于 (prev.s1.length - 1) 之前、且在最新 AST 中具有完全一致节点类型与源范围的前缀顶层块，
    // 复用块保留原对象引用、原 blockId 与原 blockDependencyRevision（前序闭合代码块/表格/公式绝不反复失效）。
    private fun compileWithSafePrefixReuse(
        prev: SessionState,
        root: ASTNode,
        prep: PreprocessedMarkdown,
        linkMap: LinkMap,
        options: DisplayOptions,
        revision: Long,
    ): List<DocumentBlock> {
        val prevBlocks = prev.doc.blocks
        val topChildren = root.children.filter {
            it.type != org.intellij.markdown.MarkdownTokenTypes.EOL &&
                it.type != org.intellij.markdown.MarkdownTokenTypes.WHITE_SPACE &&
                it.type != MarkdownElementTypes.LINK_DEFINITION
        }
        // 安全边界：至少留出末尾 1 个旧顶层块重编（因为追加可能把旧末段变成 Setext 标题/表格/松散列表/延续代码围栏）
        val safeLimit = (prevBlocks.size - 1).coerceAtLeast(0)
        var reusedCount = 0
        while (reusedCount < safeLimit && reusedCount < topChildren.size) {
            val oldBlock = prevBlocks[reusedCount]
            val newNode = topChildren[reusedCount]
            val newSpan = prep.s1ToS2.mapBackward(SourceSpan(newNode.startOffset, newNode.endOffset)).span
            if (oldBlock.s1Span == newSpan && newSpan.end < prev.s1.length && blockMatchesAstType(oldBlock, newNode)) {
                reusedCount++
            } else {
                break
            }
        }
        if (reusedCount == 0) {
            val fresh = buildBlocksFromAst(root, prep.s2Text, linkMap, prep.formulas, options, prep.s1ToS2, "doc", revision)
            return reconcileStableBlockSlots(prevBlocks, fresh)
        }
        val reused = prevBlocks.subList(0, reusedCount)
        val suffixNodes = topChildren.subList(reusedCount, topChildren.size)
        val suffixRoot = org.intellij.markdown.ast.CompositeASTNode(MarkdownElementTypes.MARKDOWN_FILE, suffixNodes)
        val suffixBlocks = buildBlocksFromAst(
            parent = suffixRoot,
            s2 = prep.s2Text,
            linkMap = linkMap,
            formulas = prep.formulas,
            options = options,
            sourceMap = prep.s1ToS2,
            slotPrefix = "doc:r$reusedCount",
            depRevision = revision,
        )
        val reconciledSuffix = reconcileStableBlockSlots(
            prevBlocks.subList(reusedCount, prevBlocks.size),
            suffixBlocks,
        )
        return ArrayList<DocumentBlock>(reused.size + reconciledSuffix.size).apply {
            addAll(reused)
            addAll(reconciledSuffix)
        }
    }

    // 完整编译后递归整棵块树对账既有 blockId 与 blockDependencyRevision（含嵌套引用/列表/折叠卡/容器子块），
    // 内容未变的顶层与嵌套块一律保留旧依赖版本，防止整篇重编令未变代码块/图表重复重算。
    private fun reconcileStableBlockSlots(
        previous: List<DocumentBlock>?,
        fresh: List<DocumentBlock>,
    ): List<DocumentBlock> {
        if (previous.isNullOrEmpty() || fresh.isEmpty()) return fresh
        val usedOldIds = HashSet<String>(previous.size)
        return fresh.mapIndexed { idx, block ->
            val matched = previous.firstOrNull { old ->
                old.blockId !in usedOldIds && old.s1Span.start == block.s1Span.start
            } ?: previous.getOrNull(idx)?.takeIf { it.blockId !in usedOldIds }
            if (matched != null) {
                usedOldIds += matched.blockId
                val reconciled = reconcileContainerChildren(matched, block)
                val unchanged = sameSemanticContent(matched, reconciled)
                val keepRev = if (unchanged) matched.blockDependencyRevision else reconciled.blockDependencyRevision
                if (matched.blockId == reconciled.blockId && keepRev == reconciled.blockDependencyRevision) reconciled
                else withBlockIdentity(reconciled, matched.blockId, keepRev)
            } else block
        }
    }

    private fun reconcileContainerChildren(matched: DocumentBlock, fresh: DocumentBlock): DocumentBlock = when {
        matched is DocumentBlock.Blockquote && fresh is DocumentBlock.Blockquote -> fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.Details && fresh is DocumentBlock.Details -> fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.StyledContainer && fresh is DocumentBlock.StyledContainer -> fresh.copy(children = reconcileStableBlockSlots(matched.children, fresh.children))
        matched is DocumentBlock.ListBlock && fresh is DocumentBlock.ListBlock -> {
            val used = HashSet<String>(matched.items.size)
            fresh.copy(items = fresh.items.mapIndexed { idx, item ->
                val old = matched.items.firstOrNull { it.blockId !in used && it.s1Span.start == item.s1Span.start }
                    ?: matched.items.getOrNull(idx)?.takeIf { it.blockId !in used }
                if (old != null) { used += old.blockId; item.copy(blockId = old.blockId, blocks = reconcileStableBlockSlots(old.blocks, item.blocks)) } else item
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

private fun hasAnyTopHtmlBlock(root: ASTNode): Boolean =
    root.children.any { it.type == MarkdownElementTypes.HTML_BLOCK }

private fun collectTopBlockRanges(root: ASTNode): List<SourceSpan> =
    root.children.map { SourceSpan(it.startOffset, it.endOffset) }

private fun collectNormalizedLinkDefs(root: ASTNode, text: CharSequence): Map<String, LinkDefinition> {
    val map = LinkedHashMap<String, LinkDefinition>()
    root.accept(object : RecursiveVisitor() {
        override fun visitNode(node: ASTNode) {
            if (node.type == MarkdownElementTypes.LINK_DEFINITION) {
                val labelNode = node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_LABEL } ?: return
                val norm = LinkMap.normalizeLabel(labelNode.getTextInNode(text)).toString()
                if (!map.containsKey(norm)) {
                    val info = LinkMap.LinkInfo.create(node, text)
                    map[norm] = LinkDefinition(norm, info.destination.toString(), info.title?.toString())
                }
            } else {
                super.visitNode(node)
            }
        }
    })
    return map
}

private fun blockMatchesAstType(block: DocumentBlock, node: ASTNode): Boolean = when (block) {
    is DocumentBlock.Paragraph -> node.type == MarkdownElementTypes.PARAGRAPH
    is DocumentBlock.Heading -> node.type.name.startsWith("ATX_") || node.type.name.startsWith("SETEXT_")
    is DocumentBlock.CodeFence -> node.type == MarkdownElementTypes.CODE_FENCE || node.type == MarkdownElementTypes.CODE_BLOCK
    is DocumentBlock.ListBlock -> node.type == MarkdownElementTypes.UNORDERED_LIST || node.type == MarkdownElementTypes.ORDERED_LIST
    is DocumentBlock.Blockquote -> node.type == MarkdownElementTypes.BLOCK_QUOTE
    is DocumentBlock.Table -> node.type == org.intellij.markdown.flavours.gfm.GFMElementTypes.TABLE
    is DocumentBlock.ThematicBreak -> node.type == org.intellij.markdown.MarkdownTokenTypes.HORIZONTAL_RULE
    is DocumentBlock.MathBlock, is DocumentBlock.ImageBlock -> node.type == MarkdownElementTypes.PARAGRAPH
    else -> false
}

// 语义等价比较：剥离 blockId、blockDependencyRevision 及派生展示字段 codeOrdinal（含嵌套容器），
// 避免仅因尾部引用触发全编时派生序号差异导致未变代码块误刷新依赖版本。
private fun sameSemanticContent(a: DocumentBlock, b: DocumentBlock): Boolean {
    if (a::class != b::class) return false
    return stripDerivedMeta(a) == stripDerivedMeta(b)
}

private fun stripDerivedMeta(block: DocumentBlock): DocumentBlock = when (block) {
    is DocumentBlock.Paragraph -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.Heading -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.CodeFence -> block.copy(blockId = "", blockDependencyRevision = 0L, codeOrdinal = 0)
    is DocumentBlock.ListBlock -> block.copy(
        blockId = "", blockDependencyRevision = 0L,
        items = block.items.map { it.copy(blockId = "", blocks = it.blocks.map(::stripDerivedMeta)) },
    )
    is DocumentBlock.Blockquote -> block.copy(blockId = "", blockDependencyRevision = 0L, children = block.children.map(::stripDerivedMeta))
    is DocumentBlock.Table -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.ThematicBreak -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.MathBlock -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.ImageBlock -> block.copy(blockId = "", blockDependencyRevision = 0L)
    is DocumentBlock.Details -> block.copy(blockId = "", blockDependencyRevision = 0L, children = block.children.map(::stripDerivedMeta))
    is DocumentBlock.StyledContainer -> block.copy(blockId = "", blockDependencyRevision = 0L, children = block.children.map(::stripDerivedMeta))
}

private fun withBlockIdentity(block: DocumentBlock, id: String, rev: Long): DocumentBlock = when (block) {
    is DocumentBlock.Paragraph -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Heading -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.CodeFence -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ListBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Blockquote -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Table -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ThematicBreak -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.MathBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.ImageBlock -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.Details -> block.copy(blockId = id, blockDependencyRevision = rev)
    is DocumentBlock.StyledContainer -> block.copy(blockId = id, blockDependencyRevision = rev)
}

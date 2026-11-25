package com.mine.mio.feature.chat.message.document

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.feature.chat.message.presentation.BlockCommitKey
import com.mine.mio.feature.chat.message.presentation.BlockResourceKind
import com.mine.mio.feature.chat.message.presentation.ConsumerKey
import com.mine.mio.feature.chat.message.presentation.DocumentCommitState
import com.mine.mio.feature.chat.message.presentation.LayoutReceipt
import com.mine.mio.feature.chat.message.presentation.PlacedRowFact
import com.mine.mio.feature.chat.message.presentation.ResumeTarget
import com.mine.mio.feature.chat.message.presentation.RowKey
import com.mine.mio.feature.chat.message.presentation.canCommitBlockResource
import com.mine.mio.feature.chat.message.presentation.canCommitDocument
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// Step 1 / K1 协议门回归：PartKey 跨空段清理稳定、四坐标区间映射、防饿死文档提交、独立块资源键、布局回执真实版本校验。
class Step1ProtocolTest {

    @Test
    fun `PartKey 在 finalParts 剥离空白 Text 后保持完全稳定且冷启动可重现`() {
        val liveParts = listOf(
            ChatMessagePart.Thinking("思考1"),
            ChatMessagePart.Text("   "), // 流式占位空白段
            ChatMessagePart.Tool(name = "read_file", arguments = "{}", toolCallId = "call-1"),
            ChatMessagePart.Text("正文段A"),
            ChatMessagePart.Text("\n"),  // 中间空白段
            ChatMessagePart.Text("正文段B"),
        )
        // 模拟 PartFlow.finalParts 过滤空白 Text
        val finalParts = liveParts.filterNot { it is ChatMessagePart.Text && it.content.isBlank() }

        val liveKeys = PartKeyMapper.map(liveParts).filterNot { it.first is PartKey.TransientBlank }
        val finalKeys = PartKeyMapper.map(finalParts)

        assertEquals(liveKeys.map { it.first }, finalKeys.map { it.first })
        assertEquals(
            listOf(
                PartKey.Thinking(0),
                PartKey.Tool("call-1"),
                PartKey.Body(0),
                PartKey.Body(1),
            ),
            finalKeys.map { it.first },
        )
    }

    @Test
    fun `四坐标区间映射支持公式占位替换、虚拟补全、不可逆皮肤与代理对边界`() {
        // S0="a$$x+1$$b" (len 9) == S1 (len 9)
        // S2="a\uE000B0\uE001b" (len 6): [1, 8) -> [1, 5) REPLACED
        // S3="a[MATH]b" (len 8): [1, 5) -> [1, 7) REPLACED, 末尾追加虚拟补全 [8, 9) VIRTUAL
        val s0ToS1 = PiecewiseIntervalMap.identity(9)
        val s1ToS2 = PiecewiseIntervalMap(
            edits = listOf(IntervalEdit(SourceSpan(1, 8), SourceSpan(1, 5), SpanRelation.REPLACED)),
            fromLength = 9,
            toLength = 6,
        )
        val s2ToS3 = PiecewiseIntervalMap(
            edits = listOf(
                IntervalEdit(SourceSpan(1, 5), SourceSpan(1, 7), SpanRelation.REPLACED),
                IntervalEdit(SourceSpan(6, 6), SourceSpan(8, 9), SpanRelation.VIRTUAL),
            ),
            fromLength = 6,
            toLength = 9,
        )
        val map = MarkdownSourceMap(s0ToS1, s1ToS2, s2ToS3)

        // 选区命中公式占位 [1, 7) -> 必须回到完整公式源范围 [1, 8)
        val mathBack = map.s3ToS0(SourceSpan(1, 7))
        assertEquals(SourceSpan(1, 8), mathBack.span)
        assertEquals(SpanRelation.REPLACED, mathBack.relation)

        // 选区命中公式后原样文字 'b' [7, 8) -> S0 的 [8, 9) IDENTITY
        val tailBack = map.s3ToS0(SourceSpan(7, 8))
        assertEquals(SourceSpan(8, 9), tailBack.span)
        assertEquals(SpanRelation.IDENTITY, tailBack.relation)

        // 命中虚拟闭合符 [8, 9) -> 显式标记 VIRTUAL 且不制造虚假源字符
        val virtualBack = map.s2ToS3.mapBackward(SourceSpan(8, 9), EndpointAffinity.TRAILING)
        assertEquals(SpanRelation.VIRTUAL, virtualBack.relation)
        assertEquals(SourceSpan(6, 6), virtualBack.span)

        // 代理对安全边界（😀 占 2 个 UTF-16 char）
        val emoji = "a😀b"
        assertEquals(1, PiecewiseIntervalMap.clampToCodePointBoundary(emoji, 2, EndpointAffinity.LEADING))
        assertEquals(3, PiecewiseIntervalMap.clampToCodePointBoundary(emoji, 2, EndpointAffinity.TRAILING))
    }

    @Test
    fun `防饿死文档提交允许同链推进与同长度升级终态并拒绝旧流式回写终态`() {
        val opts = DisplayOptions()
        val committed50 = DocumentCommitState(1L, opts, sourceRevision = 5, revealedS1Length = 50, CompletionMode.STREAMING_REPAIR)
        // 当前源已涨到 120，慢编译刚完成 80（落后于最新源 revision，但推进了已提交长度）→ 必须允许提交（防饿死）
        val slower80 = DocumentCommitState(1L, opts, sourceRevision = 8, revealedS1Length = 80, CompletionMode.STREAMING_REPAIR)
        assertTrue(canCommitDocument(1L, opts, 120, committed50, slower80))

        // 同长度 STREAMING_REPAIR -> TERMINAL 规范升级 → 必须允许提交
        val terminal80 = DocumentCommitState(1L, opts, sourceRevision = 9, revealedS1Length = 80, CompletionMode.TERMINAL)
        assertTrue(canCommitDocument(1L, opts, 80, slower80, terminal80))

        // 规范 TERMINAL 已提交后，迟到的同长度或更短 STREAMING_REPAIR → 必须拒绝
        assertFalse(canCommitDocument(1L, opts, 80, terminal80, slower80))

        // 切换 chainEpoch（编辑/换肤/重生成）→ 旧链结果拒绝
        assertFalse(canCommitDocument(2L, opts, 120, committed50, slower80))
    }

    @Test
    fun `独立块资源提交键支持无关尾增继续交付并拒绝换宽换主题或乱序旧请求`() {
        val active = BlockCommitKey(
            logicalBlockId = "blk-code-0",
            resourceKind = BlockResourceKind.CODE_HIGHLIGHT,
            chainEpoch = 3L,
            blockDependencyRevision = 10L,
            renderKey = "lang=kt|theme=dark|w=1080",
            requestEpoch = 2L,
        )
        // 同块依赖与渲染键命中（即使整文档尾巴已经又涨了 100 字，blockDependencyRevision 不变）→ 允许提交
        assertTrue(canCommitBlockResource(active, active, committed = null))

        // 乱序旧请求（requestEpoch=1 < active 2）→ 拒绝
        assertFalse(canCommitBlockResource(active, active.copy(requestEpoch = 1L), committed = null))

        // 换宽度/换主题（renderKey 变了）→ 拒绝旧宽产物
        assertFalse(canCommitBlockResource(active, active.copy(renderKey = "lang=kt|theme=light|w=720"), committed = null))

        // 换 chainEpoch → 拒绝
        assertFalse(canCommitBlockResource(active, active.copy(chainEpoch = 2L), committed = null))
    }

    @Test
    fun `LayoutReceipt 校验真实 payloadRevision 与 token_同尺寸旧稿不得冒充恢复完成`() {
        val consumer = ConsumerKey("main-chat", foregroundEpoch = 4L)
        val rowKey = RowKey("m1", PartKey.Body(0), blockSlotId = "slot-0")
        val target = ResumeTarget(
            consumerKey = consumer,
            recoveryToken = 77L,
            messageId = "m1",
            chainEpoch = 1L,
            targetSourceRevision = 12L,
            targetS1Length = 500,
            readAnchor = null,
            wasFollowing = true,
        )
        val requiredMin = mapOf(rowKey to 12L)

        // 同行数同尺寸，但 actualPayloadRevision=10 < 12 → 绝不能提前确认完成
        val stalePayloadReceipt = LayoutReceipt(
            consumerKey = consumer,
            recoveryToken = 77L,
            presentationRevision = 12L,
            layoutPassId = 1L,
            requiredRows = setOf(rowKey),
            placedRows = mapOf(rowKey to PlacedRowFact(rowKey, actualPayloadRevision = 10L, topPx = 0, bottomPx = 120, naturalHeightPx = 120)),
            viewportHeightPx = 800,
        )
        assertFalse(stalePayloadReceipt.satisfies(target, requiredMin, consumer, activeRecoveryToken = 77L))

        // 真实摆放了 revision=12 且有实际高度 → 通过
        val validReceipt = stalePayloadReceipt.copy(
            placedRows = mapOf(rowKey to PlacedRowFact(rowKey, actualPayloadRevision = 12L, topPx = 0, bottomPx = 120, naturalHeightPx = 120)),
        )
        assertTrue(validReceipt.satisfies(target, requiredMin, consumer, activeRecoveryToken = 77L))

        // 用户新回底使 recoveryToken 升级为 78 → 迟到旧回执立刻失效
        assertFalse(validReceipt.satisfies(target, requiredMin, consumer, activeRecoveryToken = 78L))
    }

    @Test
    fun `S03_S04_行内代码公式围栏代码与HTML文本保持真实源区间且未变代码块不因codeOrdinal误刷依赖`() {
        val id = DocumentId("s1", "m1", PartKey.Body(0))
        val opts = DisplayOptions()

        // 行内代码
        val codeInline = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, "a `code` z")
        assertEquals(SourceSpan(3, 7), codeInline.sourceMap.s3ToS1(SourceSpan(2, 6)).span)

        // 行内公式原子回映原式范围
        val mathInline = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, "a \$x+y\$ z")
        assertEquals(SourceSpan(2, 7), mathInline.sourceMap.s3ToS1(SourceSpan(2, 7)).span)

        // HTML 内文本真实源偏移
        val htmlInline = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, "a <span>b</span> c")
        assertEquals(SourceSpan(8, 9), htmlInline.sourceMap.s3ToS1(SourceSpan(2, 3)).span)

        // 围栏代码正文真实源偏移
        val fenced = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, "```text\ncode\n```\n\nlast")
        assertEquals(SourceSpan(8, 12), fenced.sourceMap.s3ToS1(SourceSpan(0, 4)).span)

        // S04: 尾部新增引用定义触发全编时，前序第二块未变代码保留旧 blockDependencyRevision
        val prefix = "```mermaid\ngraph TD;A-->B\n```\n\n```mermaid\ngraph TD;C-->D\n```\n\n[docs][r]"
        val compiler = ChatDocumentCompiler()
        val before = compiler.compile(id, SourceStamp(1, 1, CompletionMode.STREAMING_REPAIR), opts, prefix)
        val after = compiler.compile(id, SourceStamp(1, 2, CompletionMode.STREAMING_REPAIR), opts, "$prefix\n\n[r]: https://example.org")
        val oldCode2 = before.blocks.filterIsInstance<DocumentBlock.CodeFence>()[1]
        val newCode2 = after.blocks.filterIsInstance<DocumentBlock.CodeFence>()[1]
        assertEquals(oldCode2.blockId, newCode2.blockId)
        assertEquals(oldCode2.blockDependencyRevision, newCode2.blockDependencyRevision)
    }

    @Test
    fun `F2_F3_HTML混排跳过链接目标_实体后公式保原区间与嵌套代码块保留依赖版本`() {
        val id = DocumentId("s1", "m2", PartKey.Body(0))
        val opts = DisplayOptions()

        val dupSrc = "<span>[a](dup)dup</span>"
        val dupDoc = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, dupSrc)
        val dupPos = dupSrc.lastIndexOf("dup")
        assertEquals(SourceSpan(dupPos, dupPos + 3), dupDoc.sourceMap.s3ToS1(SourceSpan(1, 4)).span)

        val codeSrc = "<span>[a](code)`code`</span>"
        val codeDoc = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, codeSrc)
        val codePos = codeSrc.lastIndexOf("code")
        assertEquals(SourceSpan(codePos, codePos + 4), codeDoc.sourceMap.s3ToS1(SourceSpan(1, 5)).span)

        val entMathSrc = "<span>&amp; \$x+y\$</span>"
        val entMathDoc = ChatDocumentCompiler.compileCold(id, SourceStamp(1, 1, CompletionMode.TERMINAL), opts, entMathSrc)
        val mathPos = entMathSrc.indexOf('$')
        assertEquals(SourceSpan(mathPos, mathPos + 5), entMathDoc.sourceMap.s3ToS1(SourceSpan(2, 7)).span)

        // F3: 嵌套在引用块内的闭合 Mermaid 在尾部引用定义到达后仍保留旧依赖版本
        val nested = "> ```mermaid\n> graph TD;A-->B\n> ```\n\n[docs][r]"
        val compiler = ChatDocumentCompiler()
        val b1 = compiler.compile(id, SourceStamp(1, 1, CompletionMode.STREAMING_REPAIR), opts, nested)
        val b2 = compiler.compile(id, SourceStamp(1, 2, CompletionMode.STREAMING_REPAIR), opts, "$nested\n\n[r]: https://example.org")
        val oldNested = b1.blocks.filterIsInstance<DocumentBlock.Blockquote>().single().children.filterIsInstance<DocumentBlock.CodeFence>().single()
        val newNested = b2.blocks.filterIsInstance<DocumentBlock.Blockquote>().single().children.filterIsInstance<DocumentBlock.CodeFence>().single()
        assertEquals(oldNested.blockId, newNested.blockId)
        assertEquals(oldNested.blockDependencyRevision, newNested.blockDependencyRevision)
    }
}

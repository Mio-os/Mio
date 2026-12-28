package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.LivePartBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PartPatchCodecTest {

    private fun replay(base: List<ChatMessagePart>, ops: List<PartPatch>): List<ChatMessagePart>? {
        val buf = LivePartBuffer(base)
        return if (buf.apply(PartPatchCodec.toDeltas(ops))) buf.snapshot() else null
    }

    @Test
    fun computesAndAppliesTextThinkingToolAndAppendDeltas() {
        val p0 = emptyList<ChatMessagePart>()
        val p1 = listOf(ChatMessagePart.Thinking("先查", createdAt = 10L))
        val ops1 = PartPatchCodec.compute(p0, p1)
        assertEquals(listOf(PartPatch.Reset(p1)), ops1)
        assertEquals(p1, replay(p0, ops1))

        val p2 = listOf(ChatMessagePart.Thinking("先查文件", createdAt = 10L, finishedAt = 20L))
        val ops2 = PartPatchCodec.compute(p1, p2)
        assertEquals(listOf(PartPatch.AppendThinking(0, "文件", finishedAt = 20L)), ops2)
        assertEquals(p2, replay(p1, ops2))

        val toolRunning = ChatMessagePart.Tool("workenv_grep", "", """{"pattern":"foo"}""", running = true, toolCallId = "c1")
        val p3 = p2 + toolRunning
        val ops3 = PartPatchCodec.compute(p2, p3)
        assertEquals(listOf(PartPatch.AppendPart(toolRunning)), ops3)
        assertEquals(p3, replay(p2, ops3))

        val toolDone = toolRunning.copy(content = "19654 matches", running = false)
        val p4 = listOf(p2[0], toolDone, ChatMessagePart.Text("结论："))
        val ops4 = PartPatchCodec.compute(p3, p4)
        assertEquals(
            listOf(
                PartPatch.ReplacePart(1, toolDone),
                PartPatch.AppendPart(ChatMessagePart.Text("结论：")),
            ),
            ops4,
        )
        assertEquals(p4, replay(p3, ops4))

        val p5 = listOf(p2[0], toolDone, ChatMessagePart.Text("结论：通过"))
        val ops5 = PartPatchCodec.compute(p4, p5)
        assertEquals(listOf(PartPatch.AppendText(2, "通过")), ops5)
        assertEquals(p5, replay(p4, ops5))
        assertTrue(PartPatchCodec.compute(p5, p5).isEmpty())
    }

    @Test
    fun fallsBackToResetWhenPartsShrinkOrRewriteHeavily() {
        val prev = listOf(
            ChatMessagePart.Text("a"),
            ChatMessagePart.Text("b"),
            ChatMessagePart.Text("c"),
            ChatMessagePart.Text("d"),
        )
        val shrunk = prev.take(2)
        assertEquals(listOf(PartPatch.Reset(shrunk)), PartPatchCodec.compute(prev, shrunk))
        assertEquals(shrunk, replay(prev, listOf(PartPatch.Reset(shrunk))))

        val rewritten = listOf(
            ChatMessagePart.Text("x1"),
            ChatMessagePart.Text("x2"),
            ChatMessagePart.Text("x3"),
            ChatMessagePart.Text("x4"),
        )
        assertEquals(listOf(PartPatch.Reset(rewritten)), PartPatchCodec.compute(prev, rewritten))
    }

    @Test
    fun mergePreservesExactSequentialSemanticsAndCompactsAdjacentText() {
        val base = listOf(
            ChatMessagePart.Thinking("思", createdAt = 1L),
            ChatMessagePart.Text("头"),
        )
        val a = listOf(PartPatch.AppendThinking(0, "考"), PartPatch.AppendText(1, "部"))
        val b = listOf(PartPatch.AppendText(1, "追加1"))
        val c = listOf(PartPatch.AppendText(1, "追加2"))

        val merged = PartPatchCodec.merge(PartPatchCodec.merge(a, b), c)
        val seqBuf = LivePartBuffer(base)
        assertTrue(seqBuf.apply(PartPatchCodec.toDeltas(a)))
        assertTrue(seqBuf.apply(PartPatchCodec.toDeltas(b)))
        assertTrue(seqBuf.apply(PartPatchCodec.toDeltas(c)))
        val mergedApplied = replay(base, merged)
        assertEquals(seqBuf.snapshot(), mergedApplied)
        assertEquals(
            listOf(PartPatch.AppendThinking(0, "考"), PartPatch.AppendText(1, "部追加1追加2")),
            merged,
        )
    }

    @Test
    fun invalidIndexOrTypeMismatchReturnsFalseForSnapshotSelfHeal() {
        val base = listOf(ChatMessagePart.Text("hello"))
        assertFalse(LivePartBuffer(base).apply(PartPatchCodec.toDeltas(listOf(PartPatch.AppendText(3, "x")))))
        assertFalse(LivePartBuffer(base).apply(PartPatchCodec.toDeltas(listOf(PartPatch.AppendThinking(0, "x")))))
        assertFalse(LivePartBuffer(base).apply(PartPatchCodec.toDeltas(listOf(PartPatch.ReplacePart(5, ChatMessagePart.Text("y"))))))
    }

    @Test
    fun deltaWireSizeDropsByOver95PercentOnLongMultiToolReply() {
        val prefix = (1..8).map { i ->
            ChatMessagePart.Tool(
                name = "workenv_read_file",
                content = "line-$i: " + "x".repeat(2_000),
                arguments = """{"path":"file_$i.kt"}""",
                running = false,
                toolCallId = "call-$i",
            )
        }
        var fullBytes = 0L
        var deltaBytes = 0L
        val rebuiltBuf = LivePartBuffer()
        var prev: List<ChatMessagePart> = emptyList()
        val body = StringBuilder()
        repeat(120) { step ->
            body.append("| row-$step | val-$step | ok |\n")
            val next = prefix + ChatMessagePart.Text(body.toString())
            val fullEvent = ServerEvent.DisplayParts("s1", "r1", next)
            fullBytes += ServerProtocol.json.encodeToString(ServerEvent.serializer(), fullEvent).length
            val ops = PartPatchCodec.compute(prev, next)
            val deltaEvent = ServerEvent.DisplayPartsDelta("s1", "r1", step.toLong(), step + 1L, ops)
            val encoded = ServerProtocol.json.encodeToString(ServerEvent.serializer(), deltaEvent)
            deltaBytes += encoded.length
            val decoded = ServerProtocol.json.decodeFromString(ServerEvent.serializer(), encoded) as ServerEvent.DisplayPartsDelta
            assertTrue(rebuiltBuf.apply(PartPatchCodec.toDeltas(decoded.ops)))
            val rebuilt = rebuiltBuf.snapshot()
            assertNotNull(rebuilt)
            assertEquals(next, rebuilt)
            prev = rebuilt
        }
        assertTrue(
            deltaBytes * 20 < fullBytes,
            "Delta 总字节($deltaBytes) 应低于全量快照($fullBytes) 的 5%",
        )
    }

    @Test
    fun streamsToolArgumentsIncrementallyAndRoundTripsExplicitStatusAndJobId() {
        val t0 = ChatMessagePart.Tool(
            name = "workenv_write_file",
            arguments = "{\"path\":",
            running = true,
            status = com.mine.mio.core.model.ToolCallStatus.STREAMING_ARGS,
            toolCallId = "call-stream-1",
        )
        val t1 = t0.copy(arguments = "{\"path\":\"a.txt\"}")
        val ops = PartPatchCodec.compute(listOf(t0), listOf(t1))
        assertEquals(listOf(PartPatch.AppendToolArguments(0, "\"a.txt\"}")), ops)

        val merged = PartPatchCodec.merge(
            listOf(PartPatch.AppendToolArguments(0, "\"a.")),
            listOf(PartPatch.AppendToolArguments(0, "txt\"}")),
        )
        assertEquals(listOf(PartPatch.AppendToolArguments(0, "\"a.txt\"}")), merged)
        assertEquals(listOf(t1), replay(listOf(t0), merged))

        val evt = ServerEvent.DisplayPartsDelta("s1", "r1", 1L, 2L, ops)
        val wire = ServerProtocol.json.encodeToString(ServerEvent.serializer(), evt)
        assertTrue(wire.contains("\"append_tool_arguments\""), "wire=$wire")
        val decoded = ServerProtocol.json.decodeFromString(ServerEvent.serializer(), wire) as ServerEvent.DisplayPartsDelta
        assertEquals(ops, decoded.ops)

        val bg = t1.copy(
            status = com.mine.mio.core.model.ToolCallStatus.BACKGROUNDED,
            jobId = "proc_abc123",
        )
        val bgWire = ServerProtocol.json.encodeToString(ChatMessagePart.serializer(), bg)
        assertTrue(bgWire.contains("\"BACKGROUNDED\""), "bgWire=$bgWire")
        assertTrue(bgWire.contains("\"proc_abc123\""), "bgWire=$bgWire")
        assertEquals(bg, ServerProtocol.json.decodeFromString(ChatMessagePart.serializer(), bgWire))
    }
}

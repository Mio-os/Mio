package com.mine.mio.core.server.api

import com.mine.mio.core.model.ChatMessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PartPatchCodecTest {

    @Test
    fun computesAndAppliesTextThinkingToolAndAppendDeltas() {
        val p0 = emptyList<ChatMessagePart>()
        val p1 = listOf(ChatMessagePart.Thinking("先查", createdAt = 10L))
        val ops1 = PartPatchCodec.compute(p0, p1)
        assertEquals(listOf(PartPatch.Reset(p1)), ops1)
        assertEquals(p1, PartPatchCodec.apply(p0, ops1))

        val p2 = listOf(ChatMessagePart.Thinking("先查文件", createdAt = 10L, finishedAt = 20L))
        val ops2 = PartPatchCodec.compute(p1, p2)
        assertEquals(listOf(PartPatch.AppendThinking(0, "文件", finishedAt = 20L)), ops2)
        assertEquals(p2, PartPatchCodec.apply(p1, ops2))

        val toolRunning = ChatMessagePart.Tool("workenv_grep", "", """{"pattern":"foo"}""", running = true, toolCallId = "c1")
        val p3 = p2 + toolRunning
        val ops3 = PartPatchCodec.compute(p2, p3)
        assertEquals(listOf(PartPatch.AppendPart(toolRunning)), ops3)
        assertEquals(p3, PartPatchCodec.apply(p2, ops3))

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
        assertEquals(p4, PartPatchCodec.apply(p3, ops4))

        val p5 = listOf(p2[0], toolDone, ChatMessagePart.Text("结论：通过"))
        val ops5 = PartPatchCodec.compute(p4, p5)
        assertEquals(listOf(PartPatch.AppendText(2, "通过")), ops5)
        assertEquals(p5, PartPatchCodec.apply(p4, ops5))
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
        assertEquals(shrunk, PartPatchCodec.apply(prev, listOf(PartPatch.Reset(shrunk))))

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
        val seqApplied = PartPatchCodec.apply(PartPatchCodec.apply(PartPatchCodec.apply(base, a)!!, b)!!, c)
        val mergedApplied = PartPatchCodec.apply(base, merged)
        assertEquals(seqApplied, mergedApplied)
        assertEquals(
            listOf(PartPatch.AppendThinking(0, "考"), PartPatch.AppendText(1, "部追加1追加2")),
            merged,
        )
    }

    @Test
    fun invalidIndexOrTypeMismatchReturnsNullForSnapshotSelfHeal() {
        val base = listOf(ChatMessagePart.Text("hello"))
        assertNull(PartPatchCodec.apply(base, listOf(PartPatch.AppendText(3, "x"))))
        assertNull(PartPatchCodec.apply(base, listOf(PartPatch.AppendThinking(0, "x"))))
        assertNull(PartPatchCodec.apply(base, listOf(PartPatch.ReplacePart(5, ChatMessagePart.Text("y")))))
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
            val rebuilt = PartPatchCodec.apply(prev, decoded.ops)
            assertNotNull(rebuilt)
            assertEquals(next, rebuilt)
            prev = rebuilt
        }
        assertTrue(
            deltaBytes * 20 < fullBytes,
            "Delta 总字节($deltaBytes) 应低于全量快照($fullBytes) 的 5%",
        )
    }
}

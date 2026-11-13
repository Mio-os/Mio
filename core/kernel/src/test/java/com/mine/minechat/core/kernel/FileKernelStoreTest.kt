package com.mine.minechat.core.kernel

import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.agent.PendingInput
import com.mine.minechat.core.agent.PendingKind
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// P2 文件 store：往返 / last-wins / 坏行跳过 / 会话遗忘。
class FileKernelStoreTest {

    @TempDir
    lateinit var dir: File

    private fun rec(id: String, sid: String, state: RunState, turn: Int = 0, step: Int = 0) =
        RunRecord(RunId(id), sid, RunSource.USER, state, 1000L, turn, step)

    private fun pending(id: String, text: String) = PendingInput(
        id = id,
        kind = PendingKind.TURN,
        preview = text,
        message = PromptMessage("user", listOf(text)),
    )

    @Test
    fun `run 与 inbox 往返`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveRun(rec("r1", "s1", RunState.RUNNING, turn = 1, step = 2))
        store.saveInbox("s1", listOf(pending("t1", "排队一")))
        runCurrent()

        val loaded = FileKernelStore(dir, backgroundScope, io).load()
        val run = loaded.runs.single { it.runId == RunId("r1") }
        assertEquals(RunState.RUNNING, run.state)
        assertEquals(1, run.turn)
        assertEquals(2, run.step)
        assertEquals(listOf("排队一"), loaded.inboxes.getValue("s1").map { it.preview })
    }

    @Test
    fun `同 runId 后写覆盖前写`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveRun(rec("r1", "s1", RunState.RUNNING))
        store.saveRun(rec("r1", "s1", RunState.COMPLETED, turn = 1, step = 3))
        runCurrent()

        val runs = FileKernelStore(dir, backgroundScope, io).load().runs.filter { it.runId == RunId("r1") }
        assertEquals(1, runs.size, "last-wins：同 runId 只应折叠成一条")
        assertEquals(RunState.COMPLETED, runs.single().state)
        assertEquals(3, runs.single().step)
    }

    @Test
    fun `坏行与半行跳过，不影响其余记录`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveRun(rec("r1", "s1", RunState.RUNNING))
        runCurrent()
        File(dir, "runs.jsonl").appendText("{坏行\n")
        File(dir, "runs.jsonl").appendText("{\"runId\":\"r2\"}\n")

        val loaded = FileKernelStore(dir, backgroundScope, io).load()
        assertEquals(listOf(RunId("r1")), loaded.runs.map { it.runId })
    }

    @Test
    fun `forgetSession 清掉该会话的 run 与 inbox`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveRun(rec("r1", "s1", RunState.RUNNING))
        store.saveRun(rec("r2", "s2", RunState.RUNNING))
        store.saveInbox("s1", listOf(pending("t1", "x")))
        store.forgetSession("s1")
        runCurrent()

        val loaded = FileKernelStore(dir, backgroundScope, io).load()
        assertTrue(loaded.runs.none { it.sessionId == "s1" }, "s1 的记录应被清掉")
        assertEquals(listOf("s2"), loaded.runs.map { it.sessionId })
        assertTrue("s1" !in loaded.inboxes)
    }

    // ---- A2：inbox 落盘补原始 parts（Document 附件卡重启不退化） ----

    @Test
    fun `inbox parts 全量往返 — Document 与 Image 原样回读`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        val parts = listOf(
            ChatMessagePart.Text("看这份文档"),
            ChatMessagePart.Document("file:///docs/a.pdf", "年度报告.pdf"),
            ChatMessagePart.Image("file:///pics/b.png"),
        )
        store.saveInbox(
            "s1",
            listOf(
                PendingInput("t1", PendingKind.TURN, "预览", PromptMessage("user", listOf("看这份文档")), parts = parts),
            ),
        )
        runCurrent()

        val item = FileKernelStore(dir, backgroundScope, io).load().inboxes.getValue("s1").single()
        assertEquals(3, item.parts?.size, "parts 数量原样")
        val doc = item.parts?.filterIsInstance<ChatMessagePart.Document>()?.single()
        assertEquals("年度报告.pdf", doc?.fileName, "Document 附件卡不退化为 Text+Image 重建")
        assertEquals("file:///docs/a.pdf", doc?.url)
        assertEquals(1, item.parts?.filterIsInstance<ChatMessagePart.Image>()?.size)
    }

    @Test
    fun `存量行无 parts 字段：回读 null 走兜底重建（不炸）`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveInbox("s1", listOf(pending("t1", "旧格式")))
        runCurrent()

        val item = FileKernelStore(dir, backgroundScope, io).load().inboxes.getValue("s1").single()
        assertEquals(null, item.parts, "存量行 parts 缺席 = null（兜底重建路径）")
        assertEquals("旧格式", item.preview)
    }
}

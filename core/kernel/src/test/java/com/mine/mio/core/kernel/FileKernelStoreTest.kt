package com.mine.mio.core.kernel

import com.mine.mio.core.model.RunSource
import com.mine.mio.core.agent.PendingInput
import com.mine.mio.core.agent.PendingKind
import com.mine.mio.core.agent.TurnExecutor
import com.mine.mio.core.agent.TurnRequest
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RunContext
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
    fun `空收件箱读盘前收到新输入 只交付一次`() = checkColdInput(emptyList(), duringLoad = false)

    @Test
    fun `空收件箱读盘后安装快照前收到新输入 只交付一次`() = checkColdInput(emptyList(), duringLoad = true)

    @Test
    fun `已有待发时读盘前收到新输入 旧队列仍完整`() = checkColdInput(listOf("旧一", "旧二"), duringLoad = false)

    @Test
    fun `已有待发时读盘后安装快照前收到新输入 不抢用旧标识`() = checkColdInput(listOf("旧一", "旧二"), duringLoad = true)

    private fun checkColdInput(oldTexts: List<String>, duringLoad: Boolean) = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        fun files() = FileKernelStore(dir, backgroundScope, io)
        val oldItems = oldTexts.mapIndexed { index, text -> pending("t${index + 1}", text) }
        if (oldItems.isNotEmpty()) {
            files().saveInbox("s", oldItems)
            runCurrent()
            assertEquals(oldItems, files().load().inboxes.getValue("s"))
        }
        val disk = files()
        val captured = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var loads = 0
        val store = object : KernelStore by disk {
            override suspend fun load(): KernelSnapshot {
                loads++
                val snapshot = disk.load()
                captured.complete(Unit)
                release.await()
                return snapshot
            }
        }
        val kernel = AgentKernel(backgroundScope, store)
        val executed = mutableListOf<String>()
        kernel.executor = TurnExecutor { request, _ ->
            val input = (request as TurnRequest.Send).input.single() as ChatMessagePart.Text
            executed += input.content
        }
        assertTrue(kernel.reserveUserSend("s", "A"))
        val recovery = async(start = CoroutineStart.LAZY) { kernel.recover() }
        if (duringLoad) {
            recovery.start()
            captured.await()
        }
        val admission = async(start = CoroutineStart.UNDISPATCHED) {
            kernel.enqueueUserInput("s", listOf(ChatMessagePart.Text("B")))
        }
        runCurrent()
        assertTrue(captured.isCompleted, "即使 B 先抵达，也会触发恢复")
        assertFalse(admission.isCompleted, "恢复期间不能提前确认收到 B")
        recovery.start()
        runCurrent()
        assertEquals(1, loads, "并发的接纳和显式恢复只读一次快照")
        if (oldItems.isNotEmpty()) {
            val onDisk = files().load().inboxes.getValue("s").associateBy { it.id }
            assertTrue(oldItems.all { onDisk[it.id] == it }, "恢复期间进程再次退出也不能覆盖磁盘上已有待发")
        }
        release.complete(Unit)
        recovery.await()
        assertTrue(admission.await())
        runCurrent()

        val pending = kernel.inboxFor("s").pending.value
        assertEquals(oldTexts + "B", pending.map { it.preview })
        assertEquals(oldItems.map { it.id }, pending.take(oldItems.size).map { it.id })
        assertEquals(pending.size, pending.map { it.id }.distinct().size)
        assertEquals(pending.map { it.id to it.preview }, files().load().inboxes.getValue("s").map { it.id to it.preview })
        assertTrue(executed.isEmpty(), "A 持有发送预约，收件箱不能抢跑")
        val first = TurnRequest.Send("s", listOf(ChatMessagePart.Text("A")), replyId = "A", context = RunContext.user("s"))
        checkNotNull(kernel.submitReservedSend(first, "A"))
        runCurrent()
        assertEquals(listOf("A") + oldTexts + "B", executed)
        assertTrue(files().load().inboxes["s"].orEmpty().isEmpty())
    }

    @Test
    fun `scoped ledger imports once, preserves root precedence, and drops scheduled inputs on cold recovery`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val root = FileKernelStore(dir, backgroundScope, io)
        val scoped = FileKernelStore(File(dir, "scoped"), backgroundScope, io)
        root.saveRun(rec("same", "s", RunState.COMPLETED))
        scoped.saveRun(rec("same", "s", RunState.FAILED))
        scoped.saveRun(rec("child", "s", RunState.RUNNING))
        root.saveGoal("s", com.mine.mio.core.model.Goal("primary"))
        scoped.saveGoal("s", com.mine.mio.core.model.Goal("legacy"))
        root.saveInbox("s", listOf(pending("t1", "root")))
        scoped.saveInbox("s", listOf(pending("t1", "duplicate"), pending("t2", "scoped"),
            pending("t3", "old automation").copy(source = RunSource.SCHEDULE),
            pending("t4", "tracked automation").copy(source = RunSource.SCHEDULE, runId = "delivery"),
            pending("r1", "receipt").copy(kind = PendingKind.RECEIPT, source = RunSource.SUBAGENT)))
        runCurrent()
        val migrated = FileKernelStore(dir, backgroundScope, io)
        val snapshot = migrated.load()
        assertEquals(RunState.COMPLETED, snapshot.runs.single { it.runId == RunId("same") }.state)
        assertEquals(RunState.RUNNING, snapshot.runs.single { it.runId == RunId("child") }.state)
        assertEquals("primary", snapshot.goals.getValue("s").text)
        assertEquals(listOf("root", "scoped", "receipt"), snapshot.inboxes.getValue("s").map { it.preview })

        val kernel = AgentKernel(backgroundScope, migrated)
        kernel.recover()
        assertEquals(RunState.INTERRUPTED, kernel.getRun(RunId("child"))?.state)
        kernel.forget("s")
        runCurrent()
        assertTrue(File(dir, "scoped").isDirectory)
        assertTrue(FileKernelStore(dir, backgroundScope, io).load().runs.isEmpty())
    }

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
        store.saveRun(rec("r1", "s1", RunState.COMPLETED, turn = 1, step = 3).copy(resultMessageId = "reply"))
        runCurrent()

        val runs = FileKernelStore(dir, backgroundScope, io).load().runs.filter { it.runId == RunId("r1") }
        assertEquals(1, runs.size, "last-wins：同 runId 只应折叠成一条")
        assertEquals(RunState.COMPLETED, runs.single().state)
        assertEquals(3, runs.single().step)
        assertEquals("reply", runs.single().resultMessageId)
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

    @Test
    fun `inbox workspaceBindingId 往返不丢失`() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val store = FileKernelStore(dir, backgroundScope, io)
        store.saveInbox(
            "s1",
            listOf(
                PendingInput(
                    id = "r1",
                    kind = PendingKind.RECEIPT,
                    preview = "后台作业完成",
                    message = PromptMessage("user", listOf("done")),
                    workspaceBindingId = "ws-bind-42",
                ),
            ),
        )
        runCurrent()

        val item = FileKernelStore(dir, backgroundScope, io).load().inboxes.getValue("s1").single()
        assertEquals("ws-bind-42", item.workspaceBindingId)
    }

    @Test
    fun `兼容解析 Rust 写入的 DOOM_LOOP_TRIPPED 终态且坏记录不崩启动`() = runTest {
        val parsed = parseRunRecord(
            """{"runId":"r-doom","sessionId":"s1","source":"USER","state":"DOOM_LOOP_TRIPPED","startedAt":123,"failureCode":"doom_loop_tripped"}""",
        )
        assertEquals(RunState.FAILED, parsed?.state)
        assertEquals("doom_loop_tripped", parsed?.failureCode)

        // 反例：非合法 JSON 终态行在 load() 期间必须跳过而不因 checkNotNull 崩掉内核启动
        val io = UnconfinedTestDispatcher(testScheduler)
        val terminals = object : com.mine.mio.core.domain.session.RunTerminalRepository {
            override suspend fun load() = listOf(
                com.mine.mio.core.domain.session.StoredRunTerminal("r-bad", "s1", "UNKNOWN", "{not-json"),
                com.mine.mio.core.domain.session.StoredRunTerminal(
                    "r-doom",
                    "s1",
                    "DOOM_LOOP_TRIPPED",
                    """{"runId":"r-doom","sessionId":"s1","source":"USER","state":"DOOM_LOOP_TRIPPED","startedAt":123,"failureCode":"doom_loop_tripped"}""",
                ),
            )
            override suspend fun state(runId: String): String? = null
            override suspend fun commit(
                record: com.mine.mio.core.domain.session.StoredRunTerminal,
                reply: (suspend () -> Unit)?,
            ): Boolean = true
        }
        val snapshot = FileKernelStore(dir, backgroundScope, io, terminals).load()
        assertEquals(1, snapshot.runs.size)
        assertEquals(RunState.FAILED, snapshot.runs.single().state)
    }
}

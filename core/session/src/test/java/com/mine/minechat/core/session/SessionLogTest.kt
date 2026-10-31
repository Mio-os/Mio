package com.mine.minechat.core.session

import com.mine.minechat.core.model.session.SessionEvent
import com.mine.minechat.core.model.session.SessionEventDraft
import com.mine.minechat.core.model.session.SessionEventTypes
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** 事件日志 13 例：顺序/容错/滚动/续号 + 快照往返/去重/gzip + M0 重放等价（方案 §6 验收门）。 */
class SessionLogTest {

    @TempDir
    lateinit var root: File

    private fun scope() = CoroutineScope(Dispatchers.Unconfined)

    private fun draft(sid: String, type: String, payload: kotlinx.serialization.json.JsonObject) =
        SessionEventDraft(sessionId = sid, type = type, payload = payload)

    private fun empty(sid: String, type: String) = draft(sid, type, kotlinx.serialization.json.JsonObject(emptyMap()))

    /** 轮询等待（写盘在消费者协程里；不赌调度器语义，超时即失败）。 */
    private fun await(sid: String, n: Int, timeoutMs: Long = 3_000): List<SessionEvent> {
        val source = FileSessionLogSource(root)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val events = source.read(sid)
            if (events.size >= n) return events
            Thread.sleep(10)
        }
        throw AssertionError("等待 $n 条事件超时，实际 ${source.read(sid).size} 条")
    }

    @Test
    fun `追加后按序读回且 seq 单调`() {
        val log = JsonlSessionLog(root, scope())
        repeat(5) { log.append(empty("s1", SessionEventTypes.STEP_START)) }
        log.flush()

        val events = await("s1", 5)
        assertEquals(5, events.size)
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L), events.map { it.seq })
        assertTrue(events.all { it.sessionId == "s1" })
        log.close()
    }

    @Test
    fun `不同会话各落各的文件`() {
        val log = JsonlSessionLog(root, scope())
        log.append(empty("s1", SessionEventTypes.TURN_START))
        log.append(empty("s2", SessionEventTypes.TURN_START))
        log.append(empty("s2", SessionEventTypes.TURN_END))
        log.flush()

        await("s1", 1)
        assertEquals(2, await("s2", 2).size)
        assertTrue(File(root, "s1.jsonl").exists() && File(root, "s2.jsonl").exists())
        log.close()
    }

    @Test
    fun `坏行跳过且不影响后续事件`() {
        File(root, "s1.jsonl").writeText("{\"seq\":0,\"ts\":1,\"sessionId\":\"s1\",\"type\":\"turn/start\"}\n{坏行\n")
        val log = JsonlSessionLog(root, scope())
        log.append(empty("s1", SessionEventTypes.TURN_END))
        log.flush()

        val events = await("s1", 2)
        assertEquals(2, events.size)
        assertEquals(SessionEventTypes.TURN_START, events[0].type)
        assertEquals(SessionEventTypes.TURN_END, events[1].type)
        // 续号必须接在最后一条**合法**事件之后（seq = 1），而不是被坏行带偏
        assertEquals(1L, events[1].seq)
        log.close()
    }

    @Test
    fun `超过帽值后滚动，历史段仍可读且 seq 连续`() {
        val log = JsonlSessionLog(root, scope(), maxBytes = 200)
        repeat(6) { log.append(empty("s1", SessionEventTypes.STEP_START)) }
        log.flush()

        val events = await("s1", 6)
        assertEquals(listOf(0L, 1L, 2L, 3L, 4L, 5L), events.map { it.seq })
        val segs = root.listFiles { f -> f.name.startsWith("s1.") && f.name.endsWith(".jsonl") } ?: emptyArray()
        assertTrue(segs.isNotEmpty(), "应发生滚动，实际段：${segs.map { it.name }}")
        log.close()
    }

    @Test
    fun `重开实例后 seq 从最后一条续接`() {
        val first = JsonlSessionLog(root, scope())
        repeat(3) { first.append(empty("s1", SessionEventTypes.STEP_START)) }
        first.flush()
        await("s1", 3)
        first.close()

        val second = JsonlSessionLog(root, scope())
        second.append(empty("s1", SessionEventTypes.TURN_END))
        second.flush()

        val events = await("s1", 4)
        assertEquals(listOf(0L, 1L, 2L, 3L), events.map { it.seq })
        second.close()
    }

    @Test
    fun `关闭后追加静默丢弃不抛`() {
        val log = JsonlSessionLog(root, scope())
        log.close()
        log.append(empty("s1", SessionEventTypes.TURN_START))
        log.flush()
        assertEquals(0, FileSessionLogSource(root).read("s1").size)
    }

    @Test
    fun `快照小文本往返`() {
        val store = PromptSnapshotStore(root)
        val text = "[{\"role\":\"system\",\"content\":\"hi\"}]"
        val snap = store.put(text)
        assertEquals(text.toByteArray(Charsets.UTF_8).size, snap.bytes)
        assertTrue(!snap.gzip)
        assertEquals(text, store.get(snap.hash))
    }

    @Test
    fun `快照超过阈值走 gzip 且能读回`() {
        val store = PromptSnapshotStore(root)
        val text = "长".repeat(20_000)
        val snap = store.put(text)
        assertTrue(snap.gzip, ">8KB 应 gzip")
        assertEquals(text, store.get(snap.hash))
        assertTrue(File(root, "blobs/${snap.hash}.json.gz").exists())
    }

    @Test
    fun `同内容重复落盘只存一份`() {
        val store = PromptSnapshotStore(root)
        val a = store.put("same-content")
        val b = store.put("same-content")
        assertEquals(a.hash, b.hash)
        val blobs = File(root, "blobs").listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()
        assertEquals(1, blobs.size)
    }

    @Test
    fun `快照不存在返回 null 不抛`() {
        assertNull(PromptSnapshotStore(root).get("deadbeef"))
    }

    @Test
    fun `M0 重放等价：第 N 步请求从日志逐字节读回`() {
        val prompt = "[{\"role\":\"system\",\"content\":\"预设\"},{\"role\":\"user\",\"content\":\"你好\"}]"
        val snap = PromptSnapshotStore(root).put(prompt)

        val log = JsonlSessionLog(root, scope())
        log.append(empty("s1", SessionEventTypes.TURN_START))
        log.append(empty("s1", SessionEventTypes.STEP_START))
        log.append(
            draft(
                "s1",
                SessionEventTypes.PROMPT_ASSEMBLED,
                buildJsonObject {
                    put("step", 1)
                    put("hash", snap.hash)
                    put("bytes", snap.bytes)
                    put("messageCount", 2)
                    put("modelWireId", "gpt-4o")
                },
            ),
        )
        log.append(empty("s1", SessionEventTypes.STEP_END))
        log.append(empty("s1", SessionEventTypes.TURN_END))
        log.flush()

        val source = FileSessionLogSource(root)
        val events = await("s1", 5)
        val assembled = events.first { it.type == SessionEventTypes.PROMPT_ASSEMBLED }
        val hash = assembled.payload["hash"]!!.jsonPrimitive.content

        assertEquals(prompt, source.promptSnapshot(hash), "重放必须逐字节等于当次实际发送的 messages")
        assertNotNull(hash)
        log.close()
    }
}
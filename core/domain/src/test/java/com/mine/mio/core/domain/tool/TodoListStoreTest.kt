package com.mine.mio.core.domain.tool

import com.mine.mio.core.model.TodoItem
import com.mine.mio.core.model.TodoStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.io.path.createTempDirectory

// TodoListStore 单测：整表替换 / 会话隔离 / 清空 / 流引用稳定
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TodoListStoreTest {

    private val store = TodoListStore()

    private fun items(vararg pairs: Pair<String, TodoStatus>) =
        pairs.map { (text, status) -> TodoItem(text, status) }

    @Test
    fun `整表替换且回新表`() = runBlocking {
        store.replace("s1", items("写开头" to TodoStatus.IN_PROGRESS))
        store.replace(
            "s1",
            items("写开头" to TodoStatus.COMPLETED, "写结尾" to TodoStatus.IN_PROGRESS),
        )
        assertEquals(
            listOf(TodoItem("写开头", TodoStatus.COMPLETED), TodoItem("写结尾", TodoStatus.IN_PROGRESS)),
            store.list("s1").first(),
        )
    }

    @Test
    fun `会话之间互不串`() = runBlocking {
        store.replace("s1", items("A" to TodoStatus.PENDING))
        assertEquals(emptyList<TodoItem>(), store.list("s2").first())
        assertTrue(store.list("s1").first().isNotEmpty())
    }

    @Test
    fun `清空回空表`() = runBlocking {
        store.replace("s1", items("A" to TodoStatus.PENDING))
        store.clear("s1")
        assertEquals(emptyList<TodoItem>(), store.list("s1").first())
    }

    @Test
    fun `同会话流引用稳定`() {
        assertTrue(store.list("s1") === store.list("s1"))
    }

    @Test
    fun `删除会丢弃内存清单并删落盘文件`() = runBlocking {
        val dir = createTempDirectory("todo-delete").toFile()
        val persisted = TodoListStore(dir)
        persisted.replace("s1", items("A" to TodoStatus.PENDING))
        val file = File(dir, "s1.json")
        assertTrue(file.isFile, "前提：写入会落盘")
        persisted.delete("s1")
        assertTrue(!file.exists(), "删除会话后 todo 文件不得残留")
        assertEquals(emptyList<TodoItem>(), persisted.list("s1").first(), "内存清单也要丢弃")
    }

    @Test
    fun `完成五分钟后删除文件且已订阅清单变空`() = runTest {
        val dir = createTempDirectory("todo-expiry").toFile()
        val persisted = TodoListStore(dir, backgroundScope) { currentTime }
        val completed = items("A" to TodoStatus.COMPLETED)
        val flow = persisted.list("s1")
        persisted.replace("s1", completed)
        advanceTimeBy(CompletionExpiry.RETENTION_MS - 1)
        persisted.replace("s1", completed)
        assertEquals(completed, flow.value)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(flow.value.isEmpty())
        assertFalse(dir.resolve("s1.json").exists())
    }

    @Test
    fun `重开清单取消到期而其他会话仍清除`() = runTest {
        val persisted = TodoListStore(scope = backgroundScope) { currentTime }
        val completed = items("A" to TodoStatus.COMPLETED)
        persisted.replace("s1", completed)
        persisted.replace("s2", completed)
        advanceTimeBy(CompletionExpiry.RETENTION_MS - 1)
        val reopened = items("A" to TodoStatus.COMPLETED, "B" to TodoStatus.PENDING)
        persisted.replace("s1", reopened)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(reopened, persisted.list("s1").value)
        assertTrue(persisted.list("s2").value.isEmpty())
    }

    @Test
    fun `启动补清过期清单并为旧完成文件补写时间`() = runTest {
        val dir = createTempDirectory("todo-expiry-recover").toFile()
        val diskOnly = TodoListStore(dir) { 0L }
        diskOnly.replace("expired", items("A" to TodoStatus.COMPLETED))
        val legacy = dir.resolve("legacy.json")
        legacy.writeText("""{"items":[{"text":"B","status":"COMPLETED"}]}""")
        val restored = TodoListStore(dir, backgroundScope) { CompletionExpiry.RETENTION_MS + currentTime }
        runCurrent()
        assertFalse(dir.resolve("expired.json").exists(), "补清无需先打开会话")
        assertTrue(legacy.readText().contains("\"completedAt\""))
        assertEquals(items("B" to TodoStatus.COMPLETED), restored.list("legacy").value)
        advanceTimeBy(CompletionExpiry.RETENTION_MS)
        runCurrent()
        assertFalse(legacy.exists())
    }

    @Test
    fun `畸形含路径穿越的 sessionId 不得读写或误删目录外文件`() = runBlocking {
        val root = createTempDirectory("todo-traversal").toFile()
        val todoDir = File(root, "todos").apply { mkdirs() }
        val outside = File(root, "escape.json").apply { writeText("""{"secret":true}""") }
        val persisted = TodoListStore(todoDir)

        persisted.replace("../escape", items("safe" to TodoStatus.PENDING))
        assertEquals("""{"secret":true}""", outside.readText(), "目录外文件不得被覆写")

        persisted.delete("../escape")
        assertTrue(outside.isFile, "目录外文件不得被 delete 误删")
    }
}

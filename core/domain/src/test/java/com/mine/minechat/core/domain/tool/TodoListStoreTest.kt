package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/** 任务清单内存态（T2）：整表替换 / 会话隔离 / 清空 / 流引用稳定。 */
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
}

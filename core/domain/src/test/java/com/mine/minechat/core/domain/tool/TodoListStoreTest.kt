package com.mine.minechat.core.domain.tool

import com.mine.minechat.core.model.TodoItem
import com.mine.minechat.core.model.TodoStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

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
}

package com.mine.minechat.core.memory.store

import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.MemoryWriteResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** M2 ASSISTANT 域（方案 M2-1/M2-5）：域隔离读写 / 栏列共存 / 级联清理 / scope 工厂。 */
class MemoryAssistantScopeTest {

    private val a1 = MemoryScope.assistant("assistant-1")
    private val a2 = MemoryScope.assistant("assistant-2")
    private val global = MemoryScope.global()

    private fun repo(fakes: TestFakes = TestFakes()) = fakes to MemoryRepositoryImpl(fakes.file, fakes.progress, FakeMemoryRunDao())

    private class TestFakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
        val progress: FakeMemoryProgressDao = FakeMemoryProgressDao(),
        val runs: FakeMemoryRunDao = FakeMemoryRunDao(),
    )

    @Test
    fun `assistant 工厂键 = ASSISTANT 加助手 id`() {
        assertEquals(MemoryScopeType.ASSISTANT, a1.type)
        assertEquals("assistant-1", a1.id)
    }

    @Test
    fun `同名三域互不串（GLOBAL 与两助手各一份）`() = suspendTest {
        val (fakes, repo) = repo()
        for (scope in listOf(global, a1, a2)) {
            assertTrue(
                repo.writeFile(scope, MemoryCategory.COMPREHENSIVE, "设定", "内容-${scope.id}\n", "new") is MemoryWriteResult.Success,
            )
        }
        assertEquals("内容-", repo.getFile(global, MemoryCategory.COMPREHENSIVE, "设定")?.content?.trim())
        assertEquals("内容-assistant-1", repo.getFile(a1, MemoryCategory.COMPREHENSIVE, "设定")?.content?.trim())
        assertEquals("内容-assistant-2", repo.getFile(a2, MemoryCategory.COMPREHENSIVE, "设定")?.content?.trim())
        assertEquals(3, fakes.file.files.size)
    }

    @Test
    fun `同域同栏同名 + 同域两栏同名共存（栏是一等列）`() = suspendTest {
        val (_, repo) = repo()
        assertTrue(
            repo.writeFile(a1, MemoryCategory.PROFILE, "用户", "画像内容\n", "new") is MemoryWriteResult.Success,
        )
        assertTrue(
            repo.writeFile(a1, MemoryCategory.COMPREHENSIVE, "用户", "综合内容\n", "new") is MemoryWriteResult.Success,
        )
        assertEquals("画像内容", repo.getFile(a1, MemoryCategory.PROFILE, "用户")?.content?.trim())
        assertEquals("综合内容", repo.getFile(a1, MemoryCategory.COMPREHENSIVE, "用户")?.content?.trim())
    }

    @Test
    fun `助手 A 写入不冲掉助手 B 的版本（独立乐观锁）`() = suspendTest {
        val (_, repo) = repo()
        val first = (repo.writeFile(a1, MemoryCategory.COMPREHENSIVE, "状态", "A 的状态\n", "new") as MemoryWriteResult.Success).file!!
        // 同名写 B 域：互不影响，独立新建
        val second = (repo.writeFile(a2, MemoryCategory.COMPREHENSIVE, "状态", "B 的状态\n", "new") as MemoryWriteResult.Success).file!!
        assertTrue(first.version != second.version || first.content != second.content)
        // A 域用 A 的版本覆盖仍成立
        assertTrue(
            repo.writeFile(a1, MemoryCategory.COMPREHENSIVE, "状态", "A 更新\n", first.version) is MemoryWriteResult.Success,
        )
        assertEquals("B 的状态", repo.getFile(a2, MemoryCategory.COMPREHENSIVE, "状态")?.content?.trim())
    }

    @Test
    fun `deleteScopeFiles 只清本助手域（级联删除钩子口径）`() = suspendTest {
        val (_, repo) = repo()
        for (scope in listOf(global, a1, a2)) {
            repo.writeFile(scope, MemoryCategory.COMPREHENSIVE, "杂记", "x-${scope.id}\n", "new")
        }
        repo.deleteScopeFiles(a1)
        assertNull(repo.getFile(a1, MemoryCategory.COMPREHENSIVE, "杂记"))
        assertNotNull(repo.getFile(a2, MemoryCategory.COMPREHENSIVE, "杂记"))
        assertNotNull(repo.getFile(global, MemoryCategory.COMPREHENSIVE, "杂记"))
    }
}

private fun suspendTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }

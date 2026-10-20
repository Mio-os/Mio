package com.mine.minechat.core.memory.store

import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryScopeType
import com.mine.minechat.core.model.MemoryWriteResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 仓库写路径契约（方案 §4.1）：乐观锁三态 / 唯一替换 / 48KB / 护栏前置。 */
class MemoryWriteTest {

    private val global = MemoryScope.global()

    private fun repo(fakes: Fakes = Fakes()) = fakes to MemoryRepositoryImpl(fakes.file, fakes.scene, fakes.progress, FakeMemoryRunDao())

    private class Fakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
        val scene: FakeMemorySceneDao = FakeMemorySceneDao(),
        val progress: FakeMemoryProgressDao = FakeMemoryProgressDao(),
        val runs: FakeMemoryRunDao = FakeMemoryRunDao(),
    )

    private suspend fun createFood(fakes: Fakes, content: String = "- [stated] 不吃香菜\n"): com.mine.minechat.core.model.MemoryFile {
        val result = MemoryRepositoryImpl(fakes.file, fakes.scene, fakes.progress, FakeMemoryRunDao())
            .writeFile(global, "/topics/food.md", content, "new")
        return (result as MemoryWriteResult.Success).file!!
    }

    @Test
    fun `new 版本新建成功且可读回`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        assertEquals("/topics/food.md", file.path)
        assertEquals(file.content, repo.getFile(global, "/topics/food.md")?.content)
    }

    @Test
    fun `已存在时 new 冲突并回传当前内容`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        val result = repo.writeFile(global, "/topics/food.md", "别的", "new")
        val conflict = result as MemoryWriteResult.Conflict
        assertNotNull(conflict.current)
        assertEquals("- [stated] 不吃香菜\n", conflict.current!!.content)
    }

    @Test
    fun `版本匹配才写入且内容变版本变`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        val wrong = repo.writeFile(global, "/topics/food.md", "新内容", "deadbeef0000")
        assertTrue(wrong is MemoryWriteResult.Conflict)
        val right = repo.writeFile(global, "/topics/food.md", "新内容\n", file.version)
        assertTrue(right is MemoryWriteResult.Success)
        val updated = (right as MemoryWriteResult.Success).file!!
        assertTrue(updated.version != file.version)
    }

    @Test
    fun `null 版本免校验直接覆盖（UI 通道）`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        val result = repo.writeFile(global, "/topics/food.md", "覆盖\n", null)
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("覆盖\n", repo.getFile(global, "/topics/food.md")?.content)
    }

    @Test
    fun `SESSION 域文件写放行（M3 后演进：会话文件随本会话同寿）`() = suspendTest {
        val (fakes, repo) = repo()
        val session = MemoryScope(MemoryScopeType.SESSION, "s1")
        val result = repo.writeFile(session, "/notes/本局约定.md", "x", "new")
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("x", repo.getFile(session, "/notes/本局约定.md")?.content)
        assertEquals(1, fakes.file.getByScope("SESSION", "s1").size)
    }

    @Test
    fun `路径不合法被拒`() = suspendTest {
        val (_, repo) = repo()
        val result = repo.writeFile(global, "/../escape.md", "x", "new")
        assertTrue(result is MemoryWriteResult.Rejected)
    }

    @Test
    fun `敏感内容拒写（护栏前置于乐观锁）`() = suspendTest {
        val (_, repo) = repo()
        val result = repo.writeFile(global, "/topics/ids.md", "证件 11010519491231002X", "new")
        val rejected = result as MemoryWriteResult.Rejected
        assertTrue(rejected.reason.contains("拒绝写入"))
    }

    @Test
    fun `48KB 超限被拒`() = suspendTest {
        val (_, repo) = repo()
        val big = "a".repeat(48 * 1024 + 1)
        val result = repo.writeFile(global, "/topics/big.md", big, "new")
        assertTrue((result as MemoryWriteResult.Rejected).reason.contains("上限"))
    }

    @Test
    fun `str_replace 唯一匹配生效`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes, "- [stated] 不吃香菜\n- [stated] 喜欢火锅\n")
        val result = repo.replaceInFile(global, "/topics/food.md", "喜欢火锅", "喜欢清淡", null)
        assertTrue(result is MemoryWriteResult.Success)
        assertTrue(repo.getFile(global, "/topics/food.md")!!.content.contains("喜欢清淡"))
    }

    @Test
    fun `str_replace 多处匹配与找不到都被拒`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n- [stated] A\n")
        assertTrue(repo.replaceInFile(global, "/topics/food.md", "A", "B", null) is MemoryWriteResult.Rejected)
        assertTrue(repo.replaceInFile(global, "/topics/food.md", "不存在", "B", null) is MemoryWriteResult.Rejected)
    }

    @Test
    fun `空 new_str 删整行不留空行`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n- [stated] B\n- [stated] C\n")
        repo.replaceInFile(global, "/topics/food.md", "- [stated] B\n", "", null)
        assertEquals("- [stated] A\n- [stated] C\n", repo.getFile(global, "/topics/food.md")!!.content)
    }

    @Test
    fun `追加一行到已有文件`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n")
        repo.appendToFile(global, "/topics/food.md", "- [stated] B", null)
        assertEquals("- [stated] A\n- [stated] B\n", repo.getFile(global, "/topics/food.md")!!.content)
    }

    @Test
    fun `字段直写保留未知 frontmatter 键`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "---\nname: food\ncustom: keep\n---\n\n旧正文\n")
        val result = repo.updateFileFields(global, "/topics/food.md", "饮食", "忌口", listOf("吃"), "新正文\n")
        assertTrue(result is MemoryWriteResult.Success)
        val content = repo.getFile(global, "/topics/food.md")!!.content
        assertTrue(content.contains("custom: keep"))
        assertTrue(content.contains("新正文"))
    }

    @Test
    fun `删除文件与进度清理`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        val deleted = repo.deleteFile(global, "/topics/food.md", file.version)
        assertTrue(deleted is MemoryWriteResult.Success)
        assertNull(repo.getFile(global, "/topics/food.md"))
    }
}

/** JVM 挂起测试跑手（runTest 依赖不在 classpath，用 runBlocking 等价）。 */
private fun suspendTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }

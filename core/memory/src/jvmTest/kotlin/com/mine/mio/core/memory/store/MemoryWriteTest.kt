package com.mine.mio.core.memory.store

import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryScopeType
import com.mine.mio.core.model.MemoryWriteResult
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 仓库写路径契约：乐观锁三态 / 唯一替换 / 48KB / 护栏前置 / 重命名。
class MemoryWriteTest {

    private val global = MemoryScope.global()
    private val food = MemoryCategory.COMPREHENSIVE

    private fun repo(fakes: Fakes = Fakes()) = fakes to MemoryRepositoryImpl(fakes.file)

    private class Fakes(
        val file: FakeMemoryFileDao = FakeMemoryFileDao(),
    )

    private suspend fun createFood(fakes: Fakes, content: String = "- [stated] 不吃香菜\n"): MemoryFile {
        val result = MemoryRepositoryImpl(fakes.file)
            .writeFile(global, food, "饮食", content, "new")
        return (result as MemoryWriteResult.Success).file!!
    }

    @Test
    fun `new 版本新建成功且可读回`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        assertEquals("饮食", file.name)
        assertEquals(file.content, repo.getFile(global, food, "饮食")?.content)
    }

    @Test
    fun `已存在时 new 冲突并回传当前内容`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        val result = repo.writeFile(global, food, "饮食", "别的", "new")
        val conflict = result as MemoryWriteResult.Conflict
        assertNotNull(conflict.current)
        assertEquals("- [stated] 不吃香菜\n", conflict.current!!.content)
    }

    @Test
    fun `版本匹配才写入且内容变版本变`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        val wrong = repo.writeFile(global, food, "饮食", "新内容", "deadbeef0000")
        assertTrue(wrong is MemoryWriteResult.Conflict)
        val right = repo.writeFile(global, food, "饮食", "新内容\n", file.version)
        assertTrue(right is MemoryWriteResult.Success)
        val updated = (right as MemoryWriteResult.Success).file!!
        assertTrue(updated.version != file.version)
    }

    @Test
    fun `null 版本免校验：已有文件直接覆盖（UI 通道）`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        val result = repo.writeFile(global, food, "饮食", "覆盖\n", null)
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("覆盖\n", repo.getFile(global, food, "饮食")?.content)
    }

    @Test
    fun `null 版本对不存在的文件也放行（UI 通道免校验建新）`() = suspendTest {
        val (_, repo) = repo()
        val result = repo.writeFile(global, food, "新建", "x\n", null)
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("x\n", repo.getFile(global, food, "新建")?.content)
    }

    @Test
    fun `WORKSPACE 域文件写放行（工作区记忆随工作区同寿）`() = suspendTest {
        val (fakes, repo) = repo()
        val workspace = MemoryScope(MemoryScopeType.WORKSPACE, "w1")
        val result = repo.writeFile(workspace, food, "项目约定", "x", "new")
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("x", repo.getFile(workspace, food, "项目约定")?.content)
        assertEquals(1, fakes.file.getByScope("WORKSPACE", "w1").size)
    }

    @Test
    fun `文件名不合法被拒`() = suspendTest {
        val (_, repo) = repo()
        val result = repo.writeFile(global, food, "../escape", "x", "new")
        assertTrue(result is MemoryWriteResult.Rejected)
    }

    @Test
    fun `已授权范围内的数字串与资料正常落盘（仓库不设永久内容禁区）`() = suspendTest {
        val (_, repo) = repo()
        val result = repo.writeFile(global, food, "证件", "测试号 4111111111111111", "new")
        assertTrue(result is MemoryWriteResult.Success)
        assertEquals("测试号 4111111111111111", repo.getFile(global, food, "证件")?.content)
    }

    @Test
    fun `48KB 超限被拒`() = suspendTest {
        val (_, repo) = repo()
        val big = "a".repeat(48 * 1024 + 1)
        val result = repo.writeFile(global, food, "大文件", big, "new")
        assertTrue((result as MemoryWriteResult.Rejected).reason.contains("上限"))
    }

    @Test
    fun `str_replace 唯一匹配生效`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] 不吃香菜\n- [stated] 喜欢火锅\n")
        val result = repo.replaceInFile(global, food, "饮食", "喜欢火锅", "喜欢清淡", null)
        assertTrue(result is MemoryWriteResult.Success)
        assertTrue(repo.getFile(global, food, "饮食")!!.content.contains("喜欢清淡"))
    }

    @Test
    fun `str_replace 多处匹配与找不到都被拒`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n- [stated] A\n")
        assertTrue(repo.replaceInFile(global, food, "饮食", "A", "B", null) is MemoryWriteResult.Rejected)
        assertTrue(repo.replaceInFile(global, food, "饮食", "不存在", "B", null) is MemoryWriteResult.Rejected)
    }

    @Test
    fun `空 new_str 删整行不留空行`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n- [stated] B\n- [stated] C\n")
        repo.replaceInFile(global, food, "饮食", "- [stated] B\n", "", null)
        assertEquals("- [stated] A\n- [stated] C\n", repo.getFile(global, food, "饮食")!!.content)
    }

    @Test
    fun `追加一行到已有文件`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "- [stated] A\n")
        repo.appendToFile(global, food, "饮食", "- [stated] B", null)
        assertEquals("- [stated] A\n- [stated] B\n", repo.getFile(global, food, "饮食")!!.content)
    }

    @Test
    fun `字段直写保留未知 frontmatter 键且支持重命名`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes, "---\nname: 饮食\ncustom: keep\n---\n\n旧正文\n")
        val result = repo.updateFileFields(global, food, "饮食", "饮食偏好", "忌口", listOf("吃"), "新正文\n")
        assertTrue(result is MemoryWriteResult.Success)
        val content = repo.getFile(global, food, "饮食偏好")!!.content
        assertTrue(content.contains("custom: keep"))
        assertTrue(content.contains("新正文"))
        assertNull(repo.getFile(global, food, "饮食")) // 旧名已被重命名走
    }

    @Test
    fun `重命名撞已存在名被拒`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        createFood2(fakes)
        val result = repo.updateFileFields(global, food, "饮食", "口味", "忌口", emptyList(), "x\n")
        assertTrue((result as MemoryWriteResult.Rejected).reason.contains("同名"))
    }

    @Test
    fun `重命名正文超限被拒时保留原文件`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        val result = repo.updateFileFields(global, food, "饮食", "饮食偏好", "忌口", emptyList(), "x".repeat(MemoryFile.MAX_BYTES + 1))
        assertTrue(result is MemoryWriteResult.Rejected)
        assertNotNull(repo.getFile(global, food, "饮食"), "校验被拒后原文件不得被删除")
        assertNull(repo.getFile(global, food, "饮食偏好"))
    }

    private suspend fun createFood2(fakes: Fakes) {
        MemoryRepositoryImpl(fakes.file)
            .writeFile(global, food, "口味", "- y", "new")
    }

    @Test
    fun `删除文件与进度清理`() = suspendTest {
        val (fakes, repo) = repo()
        val file = createFood(fakes)
        val deleted = repo.deleteFile(global, food, "饮食", file.version)
        assertTrue(deleted is MemoryWriteResult.Success)
        assertNull(repo.getFile(global, food, "饮食"))
    }

    // ---- 常驻/顺序随内容写入保持 ----

    // 给「饮食」一个非默认顺序：建两个文件后全列重排（口味 0 / 饮食 1）。
    private suspend fun pinAndOrderFood(repo: MemoryRepositoryImpl, fakes: Fakes) {
        createFood(fakes)
        createFood2(fakes)
        repo.setPinned(global, food, "饮食", pinned = true)
        repo.reorder(global, food, listOf("口味", "饮食"))
    }

    @Test
    fun `内容写入保留常驻开关与全列顺序`() = suspendTest {
        val (fakes, repo) = repo()
        pinAndOrderFood(repo, fakes)
        val result = repo.writeFile(global, food, "饮食", "更新\n", null)
        assertTrue(result is MemoryWriteResult.Success)
        val row = repo.getFile(global, food, "饮食")!!
        assertTrue(row.pinned, "编辑后常驻开关必须保持")
        assertEquals(1, row.sortOrder, "编辑后全列顺序必须保持")
    }

    @Test
    fun `str_replace 与追加同样保留常驻`() = suspendTest {
        val (fakes, repo) = repo()
        pinAndOrderFood(repo, fakes)
        repo.replaceInFile(global, food, "饮食", "不吃香菜", "喜欢清淡", null)
        repo.appendToFile(global, food, "饮食", "- [stated] C", null)
        val row = repo.getFile(global, food, "饮食")!!
        assertTrue(row.pinned, "str_replace/追加后常驻开关必须保持")
        assertEquals(1, row.sortOrder)
    }

    @Test
    fun `重命名后常驻开关与顺序跟随`() = suspendTest {
        val (fakes, repo) = repo()
        pinAndOrderFood(repo, fakes)
        val result = repo.updateFileFields(global, food, "饮食", "饮食偏好", "忌口", emptyList(), "新正文\n")
        assertTrue(result is MemoryWriteResult.Success)
        val renamed = repo.getFile(global, food, "饮食偏好")!!
        assertTrue(renamed.pinned, "重命名后常驻开关必须跟随（写新删旧不得丢置顶态）")
        assertEquals(1, renamed.sortOrder)
    }

    // ---- 全列排序（常驻与否都参与）----

    @Test
    fun `新文件排到全列末尾`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        createFood2(fakes)
        val third = repo.writeFile(global, food, "运动", "- y", "new")
        assertTrue(third is MemoryWriteResult.Success)
        assertEquals(2, (third as MemoryWriteResult.Success).file!!.sortOrder, "第三个文件 sort_order = max + 1")
        assertEquals(0, repo.getFile(global, food, "饮食")!!.sortOrder, "老文件顺序不动")
    }

    @Test
    fun `reorder 全量重写顺序且开关不动顺序`() = suspendTest {
        val (fakes, repo) = repo()
        createFood(fakes)
        createFood2(fakes)
        repo.reorder(global, food, listOf("口味", "饮食"))
        assertEquals(0, repo.getFile(global, food, "口味")!!.sortOrder)
        assertEquals(1, repo.getFile(global, food, "饮食")!!.sortOrder)
        // 常驻开关只拨 pinned，sort_order 不动
        repo.setPinned(global, food, "饮食", pinned = true)
        val row = repo.getFile(global, food, "饮食")!!
        assertTrue(row.pinned)
        assertEquals(1, row.sortOrder, "开关常驻不得改列表序")
    }
}

// JVM 挂起测试跑手（runTest 依赖不在 classpath，用 runBlocking 等价）。
private fun suspendTest(block: suspend () -> Unit) = kotlinx.coroutines.runBlocking { block() }

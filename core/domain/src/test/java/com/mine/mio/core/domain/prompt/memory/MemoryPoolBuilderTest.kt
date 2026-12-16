package com.mine.mio.core.domain.prompt.memory

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 池装配契约：只收 pinned=true 文件；只放 body（不加标题/分隔标签）；多文件空行分隔；
// 池内顺序 = sortOrder 升序（同值按 name 兜底）；空池 = 空串；两级两栏各取各的。
class MemoryPoolBuilderTest {

    private val global = MemoryScope.global()
    private val workspace = MemoryScope.workspace("w1")

    private fun file(
        scope: MemoryScope,
        name: String,
        category: MemoryCategory = MemoryCategory.COMPREHENSIVE,
        body: String = "- $name",
        pinned: Boolean = false,
        sortOrder: Int = 0,
    ): Pair<MemoryScope, MemoryFile> = scope to MemoryFile(
        category = category,
        name = name,
        content = "---\nname: $name\n---\n$body",
        description = "$name 的描述",
        body = body,
        updatedAt = 0L,
        pinned = pinned,
        sortOrder = sortOrder,
    )

    private fun builder(vararg files: Pair<MemoryScope, MemoryFile>) =
        MemoryPoolBuilder(FakeRepo(files.toList()))

    @Test
    fun `空库四池全空串`() = runBlocking {
        val pools = builder().build(workspaceId = "w1")
        assertEquals(MemoryPools.EMPTY, pools)
    }

    @Test
    fun `只收常驻文件`() = runBlocking {
        val pools = builder(
            file(global, "甲", body = "- 甲"),
            file(global, "乙", body = "- 乙", pinned = true),
        ).build("w1")
        assertEquals("- 乙", pools.global, "非常驻文件不得进池")
    }

    @Test
    fun `只放 body 不加标题`() = runBlocking {
        val pools = builder(
            file(global, "饮食", body = "- 不吃香菜\n- 喜欢川菜", pinned = true),
        ).build("w1")
        assertEquals("- 不吃香菜\n- 喜欢川菜", pools.global)
        // 关键：不得出现 frontmatter 或标题包装
        assertTrue(!pools.global.contains("name:"), "不得含 frontmatter")
        assertTrue(!pools.global.contains("饮食"), "不得含文件名/标题")
        assertTrue(!pools.global.contains("---"), "不得含围栏")
    }

    @Test
    fun `多文件按空行分隔`() = runBlocking {
        val pools = builder(
            file(global, "甲", body = "- A", pinned = true, sortOrder = 0),
            file(global, "乙", body = "- B", pinned = true, sortOrder = 1),
        ).build("w1")
        assertEquals("- A\n\n- B", pools.global)
    }

    @Test
    fun `按 sortOrder 升序同值按名字兜底`() = runBlocking {
        val pools = builder(
            file(global, "c", body = "- c", pinned = true, sortOrder = 2),
            file(global, "a", body = "- a", pinned = true, sortOrder = 0),
            file(global, "b", body = "- b", pinned = true, sortOrder = 1),
        ).build("w1")
        assertEquals("- a\n\n- b\n\n- c", pools.global)

        val tie = builder(
            file(global, "乙", body = "- 乙", pinned = true, sortOrder = 0),
            file(global, "甲", body = "- 甲", pinned = true, sortOrder = 0),
        ).build("w1")
        // 同 sortOrder 按 name 升序（Kotlin String 自然序 = UTF-16 码点序，乙 U+4E59 < 甲 U+7532）
        assertEquals("- 乙\n\n- 甲", tie.global)
    }

    @Test
    fun `两级与两栏各取各的不串`() = runBlocking {
        val pools = builder(
            file(workspace, "工作区综合", body = "- W", pinned = true),
            file(global, "全局综合", body = "- G", pinned = true),
            file(workspace, "工作区画像", category = MemoryCategory.PROFILE, body = "- pw", pinned = true),
            file(global, "全局画像", category = MemoryCategory.PROFILE, body = "- pg", pinned = true),
        ).build("w1")

        assertEquals("- W", pools.workspace)
        assertEquals("- G", pools.global)
        assertEquals("- pw", pools.profileWorkspace)
        assertEquals("- pg", pools.profileGlobal)
    }

    @Test
    fun `无工作区时工作区池恒空`() = runBlocking {
        val pools = builder(
            file(workspace, "w", body = "- W", pinned = true),
            file(global, "g", body = "- G", pinned = true),
        ).build(workspaceId = null)

        assertEquals("", pools.workspace)
        assertEquals("- G", pools.global)
        assertEquals("", pools.profileWorkspace)
    }

    @Test
    fun `空白正文本文件跳过不产生多余分隔`() = runBlocking {
        val pools = builder(
            file(global, "甲", body = "- A", pinned = true, sortOrder = 0),
            file(global, "空", body = "   ", pinned = true, sortOrder = 1),
            file(global, "乙", body = "- B", pinned = true, sortOrder = 2),
        ).build("w1")
        assertEquals("- A\n\n- B", pools.global, "空正文不占位、不产生三重换行")
    }

    @Test
    fun `常驻记忆跨池共享 48KiB 预算并附 memory_read 索引`() = runBlocking {
        val block20k = "A".repeat(20 * 1024)
        val pools = builder(
            file(workspace, "ws_big", body = block20k, pinned = true, sortOrder = 0),
            file(global, "g1", body = block20k, pinned = true, sortOrder = 0),
            file(global, "g2", body = block20k, pinned = true, sortOrder = 1),
        ).build("w1")
        assertEquals(block20k, pools.workspace)
        assertTrue(pools.global.contains("memory_read"), "超 48KiB 预算应附 memory_read 索引提示")
        assertTrue(pools.global.contains("g2"), "被省略的常驻文件名应在索引提示中列出")
        assertTrue(pools.workspace.toByteArray().size + pools.global.toByteArray().size < 52 * 1024)
    }

    @Test
    fun `CJK 多字节常驻记忆严格按 UTF-8 字节截断不超 48KiB 硬预算`() = runBlocking {
        // 30,000 个中文字符 = 90,000 UTF-8 字节（远超 48 KiB 字节上限，但字符数 < 49,152）
        val cjk30k = "记".repeat(30_000)
        val pools = builder(
            file(workspace, "ws_cjk", body = cjk30k, pinned = true, sortOrder = 0),
            file(global, "g_cjk", body = "备".repeat(5_000), pinned = true, sortOrder = 1),
        ).build("w1")
        val totalUtf8Bytes = pools.workspace.toByteArray(Charsets.UTF_8).size +
            pools.global.toByteArray(Charsets.UTF_8).size
        // 反例防护：若误按 UTF-16 字符数截断，totalUtf8Bytes 会飙到 ~90 KiB；按 UTF-8 字节截断必须落于 48 KiB 预算附近
        assertTrue(totalUtf8Bytes < 52 * 1024, "CJK 常驻记忆不得按字符数放行超 48KiB；实际字节=$totalUtf8Bytes")
        assertTrue(pools.workspace.length < cjk30k.length, "超 48KiB 的中文块必须被截断")
    }

    // 只真实现 getFiles（池装配唯一消费面）。
    private class FakeRepo(private val rows: List<Pair<MemoryScope, MemoryFile>>) : MemoryRepository {
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> = flowOf(getFilesSync(scope))
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = getFilesSync(scope)
        private fun getFilesSync(scope: MemoryScope) = rows.filter { it.first == scope }.map { it.second }
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? = TODO()
        override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult = TODO()
        override suspend fun deleteScopeFiles(scope: MemoryScope): Unit = TODO()
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean): Unit = TODO()
        override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>): Unit = TODO()
    }
}
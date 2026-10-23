package com.mine.minechat.core.domain.prompt.memory

import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 池装配契约（用户 2026-10-23 裁定的格式）：
 *  - 只收 `pinned = true` 的文件；
 *  - **只放 body**，不加标题、不加分隔标签；
 *  - 多文件用空行（`\n\n`）分隔；
 *  - 池内顺序 = `sortOrder` 升序（同值按 name 兜底）；
 *  - 空池 = 空串；六级各取各的（级间不串、栏间不串）。
 */
class MemoryPoolBuilderTest {

    private val global = MemoryScope.global()
    private val assistant = MemoryScope.assistant("a1")
    private val session = MemoryScope.session("s1")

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
    fun `空库六级全空串`() = runBlocking {
        val pools = builder().build(sessionId = "s1", assistantId = "a1")
        assertEquals(MemoryPools.EMPTY, pools)
    }

    @Test
    fun `只收常驻文件`() = runBlocking {
        val pools = builder(
            file(global, "甲", body = "- 甲"),
            file(global, "乙", body = "- 乙", pinned = true),
        ).build("s1", "a1")
        assertEquals("- 乙", pools.global, "非常驻文件不得进池")
    }

    @Test
    fun `只放 body 不加标题`() = runBlocking {
        val pools = builder(
            file(global, "饮食", body = "- 不吃香菜\n- 喜欢川菜", pinned = true),
        ).build("s1", "a1")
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
        ).build("s1", "a1")
        assertEquals("- A\n\n- B", pools.global)
    }

    @Test
    fun `按 sortOrder 升序同值按名字兜底`() = runBlocking {
        val pools = builder(
            file(global, "c", body = "- c", pinned = true, sortOrder = 2),
            file(global, "a", body = "- a", pinned = true, sortOrder = 0),
            file(global, "b", body = "- b", pinned = true, sortOrder = 1),
        ).build("s1", "a1")
        assertEquals("- a\n\n- b\n\n- c", pools.global)

        val tie = builder(
            file(global, "乙", body = "- 乙", pinned = true, sortOrder = 0),
            file(global, "甲", body = "- 甲", pinned = true, sortOrder = 0),
        ).build("s1", "a1")
        // 同 sortOrder 按 name 升序（Kotlin String 自然序 = UTF-16 码点序，乙 U+4E59 < 甲 U+7532）
        assertEquals("- 乙\n\n- 甲", tie.global)
    }

    @Test
    fun `三级与两栏各取各的不串`() = runBlocking {
        val pools = builder(
            file(session, "会话综合", body = "- S", pinned = true),
            file(assistant, "助手综合", body = "- A", pinned = true),
            file(global, "全局综合", body = "- G", pinned = true),
            file(session, "会话画像", category = MemoryCategory.PROFILE, body = "- ps", pinned = true),
            file(assistant, "助手画像", category = MemoryCategory.PROFILE, body = "- pa", pinned = true),
            file(global, "全局画像", category = MemoryCategory.PROFILE, body = "- pg", pinned = true),
        ).build("s1", "a1")

        assertEquals("- S", pools.session)
        assertEquals("- A", pools.assistant)
        assertEquals("- G", pools.global)
        assertEquals("- ps", pools.profileSession)
        assertEquals("- pa", pools.profileAssistant)
        assertEquals("- pg", pools.profileGlobal)
    }

    @Test
    fun `语境缺失的级恒空`() = runBlocking {
        // 全局沉淀路：sessionId/assistantId 均 null ⇒ 只有全局池有值
        val pools = builder(
            file(session, "s", body = "- S", pinned = true),
            file(assistant, "a", body = "- A", pinned = true),
            file(global, "g", body = "- G", pinned = true),
        ).build(sessionId = null, assistantId = null)

        assertEquals("", pools.session)
        assertEquals("", pools.assistant)
        assertEquals("- G", pools.global)
        assertEquals("", pools.profileSession)
        assertEquals("", pools.profileAssistant)
    }

    @Test
    fun `空白正文本文件跳过不产生多余分隔`() = runBlocking {
        val pools = builder(
            file(global, "甲", body = "- A", pinned = true, sortOrder = 0),
            file(global, "空", body = "   ", pinned = true, sortOrder = 1),
            file(global, "乙", body = "- B", pinned = true, sortOrder = 2),
        ).build("s1", "a1")
        assertEquals("- A\n\n- B", pools.global, "空正文不占位、不产生三重换行")
    }

    /** 只真实现 getFiles（池装配唯一消费面）。 */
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
        override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean, sortOrder: Int): Unit = TODO()
        override suspend fun reorderPinned(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>): Unit = TODO()
        override suspend fun deleteSessionMemory(sessionId: String): Unit = TODO()
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>): Unit = TODO()
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = flowOf(emptyList())
        override suspend fun clearRuns(scope: MemoryScope): Unit = TODO()
    }
}

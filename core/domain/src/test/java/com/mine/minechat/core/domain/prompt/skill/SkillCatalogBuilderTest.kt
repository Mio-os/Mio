package com.mine.minechat.core.domain.prompt.skill

import com.mine.minechat.core.domain.repository.ListSkillResult
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.model.SkillFileEntry
import com.mine.minechat.core.model.SkillSummary
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

// 技能目录池构造器单测：格式（· 名字：描述）/ 顺序 = 仓库扫描序 / 空目录 = 空串
class SkillCatalogBuilderTest {

    @Test
    fun buildsOrderedCatalogLines() = runTest {
        val repo = FakeRepo(
            listOf(
                SkillSummary("excel", "公式排错", 1, true, 0),
                SkillSummary("写作风格", "统一行文", 1, true, 0),
            ),
        )
        assertEquals("· excel：公式排错\n· 写作风格：统一行文", SkillCatalogBuilder.build(repo))
    }

    @Test
    fun emptySkillsYieldEmptyString() = runTest {
        assertEquals("", SkillCatalogBuilder.build(FakeRepo(emptyList())))
    }

    private class FakeRepo(
        private val summaries: List<SkillSummary>,
    ) : SkillRepository {
        override val errorMessage: String? = null
        override suspend fun list() = ListSkillResult(summaries)
        override suspend fun create(name: String, description: String) = true
        override suspend fun delete(name: String) = true
        override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = emptyList()
        override suspend fun readText(name: String, relPath: String): String? = null
        override suspend fun writeText(name: String, relPath: String, content: String) = true
        override suspend fun createFolder(name: String, relPath: String) = true
        override suspend fun deleteEntry(name: String, relPath: String) = true
    }
}

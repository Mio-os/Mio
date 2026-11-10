package com.mine.minechat.core.skill

import com.mine.minechat.core.skill.SkillRepositoryImpl.Companion.catalogDigest
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// 仓库契约：创建/列表/树/读写/删除 + 越界守卫（临时目录真盘）
class SkillRepositoryImplTest {

    private fun newRepo(): Pair<SkillRepositoryImpl, java.io.File> {
        val dir = Files.createTempDirectory("skills").toFile()
        return SkillRepositoryImpl(dir) to dir
    }

    @Test
    fun createThenListAndTree() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("写作风格", "统一行文风格"))
        val list = repo.list()
        assertEquals(1, list.summaries.size)
        val summary = list.summaries.first()
        assertEquals("写作风格", summary.name)
        assertEquals("统一行文风格", summary.description)
        assertTrue(summary.hasSkillMd)
        assertEquals(1, summary.fileCount)

        // 附属文件与目录
        assertTrue(repo.createFolder("写作风格", "references"))
        assertTrue(repo.writeText("写作风格", "references/api.md", "# API 笔记"))
        val tree = repo.tree("写作风格", "")
        assertNotNull(tree)
        assertEquals(2, tree.size) // SKILL.md + references/
        assertTrue(tree.first { it.name == "references" }.isDir)
        val sub = repo.tree("写作风格", "references")
        assertNotNull(sub)
        assertEquals("api.md", sub.single().name)
        assertEquals("references/api.md", sub.single().relPath)
    }

    @Test
    fun readTextReturnsSkillMd() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a", "描述"))
        val text = repo.readText("a", "SKILL.md")
        assertNotNull(text)
        assertTrue(text.contains("name: a"))
    }

    @Test
    fun missingSkillReadsNull() = runTest {
        val (repo, _) = newRepo()
        assertNull(repo.readText("不存在", "SKILL.md"))
        assertNotNull(repo.errorMessage)
    }

    @Test
    fun createDuplicateRejected() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a", "x"))
        assertFalse(repo.create("a", "y"))
        assertEquals("已有同名技能", repo.errorMessage)
    }

    @Test
    fun createIllegalNameRejected() = runTest {
        val (repo, _) = newRepo()
        assertFalse(repo.create("../escape", "x"))
        assertFalse(repo.create("a/b", "x"))
        assertFalse(repo.create("  ", "x"))
    }

    @Test
    fun pathEscapeRejected() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a", "x"))
        // .. 前缀一律拒（守卫设在入口，canonical 化不参与放行）
        assertNull(repo.readText("a", "../../主库.db"))
        assertNull(repo.readText("a", "../a/SKILL.md"))
        assertNull(repo.tree("a", "../.."))
        assertFalse(repo.writeText("a", "../outside.txt", "x"))
    }

    @Test
    fun deleteEntryAndDeleteSkill() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a", "x"))
        assertTrue(repo.writeText("a", "notes.md", "n"))
        assertTrue(repo.deleteEntry("a", "notes.md"))
        assertFalse(repo.deleteEntry("a", "")) // 拒删技能根
        assertTrue(repo.delete("a"))
        assertTrue(repo.list().summaries.isEmpty())
    }

    @Test
    fun flatFileSkillListed() = runTest {
        val (repo, dir) = newRepo()
        File(dir, "flat-skill.md").writeText("---\nname: flat-skill\ndescription: 平铺技能\n---\n正文")
        val list = repo.list()
        assertEquals(1, list.summaries.size)
        assertEquals("flat-skill", list.summaries.single().name)
        assertEquals("平铺技能", list.summaries.single().description)
    }

    @Test
    fun brokenSkillMdStillListedWithFallbackDescription() = runTest {
        val (repo, dir) = newRepo()
        val skillDir = File(dir, "broken").apply { mkdirs() }
        File(skillDir, "SKILL.md").writeText("没有 frontmatter 的正文")
        val summary = repo.list().summaries.single()
        assertEquals("broken", summary.name)
        assertTrue(summary.description.contains("将被忽略"))
    }

    @Test
    fun catalogDigestStableAndSensitive() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a", "x"))
        assertTrue(repo.create("b", "y"))
        val d1 = catalogDigest(repo.list().summaries)
        val d2 = catalogDigest(repo.list().summaries)
        assertEquals(d1, d2) // 同目录稳定
        assertTrue(repo.create("c", "z"))
        val d3 = catalogDigest(repo.list().summaries)
        assertTrue(d1 != d3) // 目录变化必变
    }

    private fun File(parent: java.io.File, child: String) = java.io.File(parent, child)
}

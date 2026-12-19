package com.mine.mio.core.skill

import com.mine.mio.core.skill.SkillRepositoryImpl.Companion.catalogDigest
import kotlinx.coroutines.test.runTest
import java.io.RandomAccessFile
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
        assertTrue(repo.create("写作风格"))
        // 创建 = 只建目录（SKILL.md 不自动生成，2026-11-10 用户裁定）
        val created = repo.list().summaries.single()
        assertEquals("写作风格", created.name)
        assertFalse(created.hasSkillMd)
        assertEquals(0, created.fileCount)

        // 用户在详情页自建 SKILL.md（模板预填）+ 附属文件与目录
        assertTrue(repo.writeText("写作风格", "SKILL.md", repo.skillMdTemplate("写作风格")))
        assertTrue(repo.createFolder("写作风格", "references"))
        assertTrue(repo.writeText("写作风格", "references/api.md", "# API 笔记"))
        val listed = repo.list().summaries.single()
        assertTrue(listed.hasSkillMd)
        assertEquals(2, listed.fileCount)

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
    fun skillMdTemplateCarriesFrontmatter() {
        val (repo, _) = newRepo()
        val template = repo.skillMdTemplate("a")
        assertTrue(template.startsWith("---\n"))
        assertTrue(template.contains("name: a"))
        assertTrue(template.contains("description:"))
    }

    @Test
    fun readTextReturnsSkillMd() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a"))
        assertTrue(repo.writeText("a", "SKILL.md", repo.skillMdTemplate("a")))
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
        assertTrue(repo.create("a"))
        assertFalse(repo.create("a"))
        assertEquals("已有同名技能", repo.errorMessage)
    }

    @Test
    fun createIllegalNameRejected() = runTest {
        val (repo, _) = newRepo()
        assertFalse(repo.create("../escape"))
        assertFalse(repo.create("a/b"))
        assertFalse(repo.create("  "))
    }

    @Test
    fun pathEscapeRejected() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a"))
        // .. 前缀一律拒（守卫设在入口，canonical 化不参与放行）
        assertNull(repo.readText("a", "../../主库.db"))
        assertNull(repo.readText("a", "../a/SKILL.md"))
        assertNull(repo.tree("a", "../.."))
        assertFalse(repo.writeText("a", "../outside.txt", "x"))
    }

    @Test
    fun skillNameTraversalCannotAccessOrDeleteSiblingDir() = runTest {
        val parent = Files.createTempDirectory("app-root").toFile()
        val skillsDir = File(parent, "skills").also { it.mkdirs() }
        val sibling = File(parent, "workenv").also { it.mkdirs() }
        val keep = File(sibling, "SKILL.md").also { it.writeText("keep") }
        val repo = SkillRepositoryImpl(skillsDir)

        assertNull(repo.readText("../workenv", "SKILL.md"))
        assertNull(repo.tree("../workenv", ""))
        assertFalse(repo.writeText("../workenv", "pwn.txt", "x"))
        assertFalse(repo.delete("../workenv"))
        assertTrue(keep.exists())
    }

    @Test
    fun deleteEntryAndDeleteSkill() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("a"))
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
    fun `带 md 后缀的目录技能不冒充另一个平铺技能`() = runTest {
        val (repo, _) = newRepo()
        assertTrue(repo.create("report.md"))
        assertTrue(repo.writeText("report.md", "SKILL.md", "保留正文"))
        assertNull(repo.tree("report", ""))
        assertFalse(repo.writeText("report", "SKILL.md", "覆盖"))
        assertFalse(repo.delete("report"))
        assertEquals("保留正文", repo.readText("report.md", "SKILL.md"))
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
        assertTrue(repo.create("a"))
        assertTrue(repo.create("b"))
        val d1 = catalogDigest(repo.list().summaries)
        val d2 = catalogDigest(repo.list().summaries)
        assertEquals(d1, d2) // 同目录稳定
        assertTrue(repo.create("c"))
        val d3 = catalogDigest(repo.list().summaries)
        assertTrue(d1 != d3) // 目录变化必变
    }

    @Test
    fun `平铺单文件技能可浏览读写删除且拒绝越界`() = runTest {
        val (repo, dir) = newRepo()
        File(dir, "flat-demo.md").writeText("---\nname: flat-demo\ndescription: 平铺技能\n---\n执行步骤正文")
        val listed = repo.list().summaries
        assertTrue(listed.any { it.name == "flat-demo" && it.hasSkillMd })
        val content = repo.readText("flat-demo", SkillFrontmatter.FILE_NAME)
        assertTrue(content != null && "执行步骤正文" in content)
        assertEquals(listOf("SKILL.md"), repo.tree("flat-demo", "")!!.map { it.relPath })
        assertTrue(repo.writeText("flat-demo", "SKILL.md", "更新后的正文"))
        assertEquals("更新后的正文", File(dir, "flat-demo.md").readText())
        assertEquals("更新后的正文", repo.readText("flat-demo", "SKILL.md"))
        assertFalse(repo.writeText("flat-demo", "../outside.md", "越界"))
        assertFalse(repo.writeText("flat-demo", "other.txt", "平铺不存在附属目录"))
        assertNull(repo.readText("flat-demo", "other.txt"))
        assertTrue(repo.delete("flat-demo"))
        assertFalse(File(dir, "flat-demo.md").exists())
    }

    @Test
    fun oversizedSkillAndBundledFilesRejectedWithoutFullRead() = runTest {
        val (repo, dir) = newRepo()
        assertTrue(repo.create("huge"))
        val bigFile = File(File(dir, "huge"), "SKILL.md")
        RandomAccessFile(bigFile, "rw").use { it.setLength(2L * 1024L * 1024L) }

        assertNull(repo.readText("huge", "SKILL.md"))
        assertEquals("文件超过 1MB，不支持在线编辑", repo.errorMessage)

        val bundledDir = Files.createTempDirectory("bundled-huge").toFile()
        val bundledSkillDir = File(bundledDir, "giant").apply { mkdirs() }
        val bundledBig = File(bundledSkillDir, "SKILL.md")
        RandomAccessFile(bundledBig, "rw").use { it.setLength(2L * 1024L * 1024L) }
        val roots = listOf(BundledSkillRoot(namespace = "p1", label = "Plugin1", dir = bundledDir))
        assertNull(BundledSkillScanner.read(roots, "p1/giant", 1_000_000))
        assertTrue(BundledSkillScanner.list(roots).isEmpty())
    }

    private fun File(parent: java.io.File, child: String) = java.io.File(parent, child)
}

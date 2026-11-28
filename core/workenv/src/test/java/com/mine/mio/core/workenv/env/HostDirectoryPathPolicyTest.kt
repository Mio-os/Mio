package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.filecore.FileOps
import com.mine.mio.core.workenv.filecore.WorkEnvFileException
import com.mine.mio.core.workenv.store.WorkEnvMetaIo
import com.mine.mio.core.workenv.store.WorkEnvStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class HostDirectoryPathPolicyTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `HOST_SANDBOX 允许根内相对路径与兼容挂载并拦截越界逃逸`() {
        val project = File(tempDir, "proj").apply { mkdirs() }
        val skills = File(tempDir, "skills").apply { mkdirs() }
        val outside = File(tempDir, "outside").apply { mkdirs() }
        File(outside, "secret.txt").writeText("top-secret")
        File(project, "src").mkdirs()
        File(project, "src/main.kt").writeText("fun main() {}")
        File(skills, "demo/SKILL.md").apply { parentFile.mkdirs(); writeText("# demo") }

        val policy = HostDirectoryPathPolicy(project, skillsDir = skills, allowHostDirect = false)
        val inside = policy.resolve(policy.defaultCwd, "src\\main.kt")
        assertEquals(project.canonicalFile, inside.root)
        assertEquals("src/main.kt", inside.rel)
        assertEquals("fun main() {}", FileOps.readText(inside.root, inside.rel).text)

        val compatWorkspace = policy.resolve(policy.defaultCwd, "/workspace/src/main.kt")
        assertEquals("src/main.kt", compatWorkspace.rel)

        val skillPath = policy.resolve(policy.defaultCwd, "skills/demo/SKILL.md")
        assertTrue(skillPath.skills)
        assertEquals("demo/SKILL.md", skillPath.rel)

        assertThrows(WorkEnvFileException::class.java) {
            policy.resolve(policy.defaultCwd, "../outside/secret.txt")
        }
        assertThrows(WorkEnvFileException::class.java) {
            policy.resolve(policy.defaultCwd, File(outside, "secret.txt").absolutePath)
        }
        assertNull(policy.directory("../outside"))
    }

    @Test
    fun `HOST_DIRECT 允许读取和写入宿主机工作区外的合法绝对路径`() {
        val project = File(tempDir, "proj").apply { mkdirs() }
        val external = File(tempDir, "external").apply { mkdirs() }
        val externalFile = File(external, "note.txt").apply { writeText("hello host") }

        val policy = HostDirectoryPathPolicy(project, allowHostDirect = true)
        val resolved = policy.resolve(policy.defaultCwd, externalFile.absolutePath)
        assertEquals("hello host", FileOps.readText(resolved.root, resolved.rel).text)

        val newFile = File(external, "sub/created.txt")
        val resolvedNew = policy.resolve(policy.defaultCwd, newFile.absolutePath)
        FileOps.write(resolvedNew.root, resolvedNew.rel, "written-direct")
        assertEquals("written-direct", newFile.readText())

        val listed = FileOps.list(resolved.root, "")
        assertTrue(listed.any { it.name == "note.txt" })
    }

    @Test
    fun `HostDirectoryRootView 支持浏览读写创建导入删除与二进制嗅探`() {
        val root = File(tempDir, "host_view").apply { mkdirs() }
        val view = HostDirectoryRootView(root)

        assertEquals("docs", view.createEntry("", "docs", isDirectory = true))
        view.writeText("docs/readme.md", "你好世界")
        assertEquals("你好世界", view.readText("docs/readme.md", 4096).text)

        val imported = view.importBytes("docs", "a.bin", byteArrayOf(0, 1, 2, 3))
        assertEquals("docs/a.bin", imported)
        assertTrue(view.readText(imported, 4096).binary)

        val entries = view.list("docs", 50)
        assertEquals(2, entries.size)
        assertTrue(view.delete("docs/a.bin") > 0)
        assertFalse(File(root, "docs/a.bin").exists())
    }

    @Test
    fun `存量无 kind 的 meta 兼容解码为 ANDROID_PROOT 且删除宿主机工作区不删真实目录`() {
        val baseDir = File(tempDir, "workenv_base")
        val store = WorkEnvStore(baseDir)

        // 模拟老版本 meta.json（无 kind/hostPath 字段）
        val legacyDir = File(store.envsDir(), "legacy-1").apply { mkdirs() }
        File(legacyDir, "files").mkdirs()
        File(legacyDir, WorkEnvMetaIo.META_FILE_NAME).writeText(
            """{"formatVersion":1,"id":"legacy-1","name":"旧工作区","createdAt":1,"updatedAt":2}""",
        )
        val legacy = store.getById("legacy-1")
        assertNotNull(legacy)
        assertEquals(WorkEnvKind.ANDROID_PROOT, legacy?.kind)
        assertEquals("", legacy?.hostPath)

        // 新建宿主机工作区：删除只清元数据目录，不动真实项目文件
        val hostProject = File(tempDir, "real_project").apply { mkdirs() }
        val importantFile = File(hostProject, "keep.txt").apply { writeText("precious") }
        val created = store.createHost("本机项目", hostProject.absolutePath, directAccess = true)
        assertEquals(WorkEnvKind.HOST_DIRECT, created.kind)
        assertEquals(hostProject.canonicalFile, store.filesDirFor(created.id)?.canonicalFile)

        store.delete(created.id)
        assertNull(store.getById(created.id))
        assertTrue(importantFile.isFile)
        assertEquals("precious", importantFile.readText())
    }
}

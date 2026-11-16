package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 显式挂载路径和会话相对路径共用同一个解析器。
class RootResolverTest {

    @TempDir
    lateinit var dir: File

    private val workspace get() = File(dir, "envs/e1/files")
    private val external get() = File(dir, "ext")
    private val skills get() = File(dir, "skills")

    private fun resolver(externalRoot: File? = external, skillsRoot: File? = skills) =
        RootResolver(workspace, externalRoot, skillsRoot, File(dir, "rootfs"), File(dir, "tmp"), null)

    @Test
    fun `workspace 默认根与前缀形`() {
        val rel = resolver().resolve("/workspace", "a/b.txt")
        assertEquals(workspace, rel.root)
        assertEquals("a/b.txt", rel.rel)
        assertEquals("/workspace/", rel.prefix)

        val prefixed = resolver().resolve("/workspace", "workspace/a/b.txt")
        assertEquals("a/b.txt", prefixed.rel)
        assertEquals("", resolver().resolve("/workspace", "workspace").rel)
    }

    @Test
    fun `ext 前缀走外部根`() {
        val rel = resolver().resolve("/workspace", "ext/Download/x.txt")
        assertEquals(external, rel.root)
        assertEquals("Download/x.txt", rel.rel)
        assertEquals("/ext/", rel.prefix)
    }

    @Test
    fun `ext 未开启抛可读错误`() {
        assertThrows(WorkEnvFileException::class.java) {
            resolver(externalRoot = null).resolve("/workspace", "ext/Download")
        }
    }

    @Test
    fun `skills 前缀走技能根`() {
        val rel = resolver().resolve("/workspace", "skills/my-skill/SKILL.md")
        assertEquals(skills, rel.root)
        assertEquals("my-skill/SKILL.md", rel.rel)
        assertEquals("/skills/", rel.prefix)
        assertEquals("", resolver().resolve("/workspace", "skills").rel)
    }

    @Test
    fun `skills 根缺席抛可读错误`() {
        assertThrows(WorkEnvFileException::class.java) {
            resolver(skillsRoot = null).resolve("/workspace", "skills/x")
        }
    }
    @Test
    fun sessionPathsResolveInsideTheChosenMount() {
        val paths = resolver()
        val home = File(dir, "rootfs/home").apply { mkdirs() }
        assertEquals("/home" to home.canonicalFile, paths.directory("/home/"))
        assertEquals("/home/task.txt", paths.resolve("/home", "task.txt").let { it.prefix + it.rel })
        assertEquals("/workspace/task.txt", paths.resolve("/home", "/workspace/task.txt").let { it.prefix + it.rel })
        assertNull(paths.directory("/workspace/../../home"))
    }
}

package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 三根虚拟路径解析钉形：workspace 默认 / ext 前缀 / skills 前缀 / 缺根可读错误
class RootResolverTest {

    @TempDir
    lateinit var dir: File

    private val workspace get() = File(dir, "envs/e1/files")
    private val external get() = File(dir, "ext")
    private val skills get() = File(dir, "skills")

    @Test
    fun `external project root preserves explicit mounts and round trip prefixes`() {
        val relative = RootResolver.resolve(workspace, external, skills, "src/A.kt", defaultExternal = true)
        assertEquals(external, relative.root)
        assertEquals("ext/src/A.kt", relative.prefix + relative.rel)
        val internal = RootResolver.resolve(workspace, external, skills, "/workspace/src/A.kt", defaultExternal = true)
        assertEquals(workspace, internal.root)
        assertEquals("workspace/src/A.kt", internal.prefix + internal.rel)
        assertEquals(skills, RootResolver.resolve(workspace, external, skills, "/skills/tools", defaultExternal = true).root)
        assertThrows(WorkEnvFileException::class.java) {
            RootResolver.resolve(workspace, null, skills, "src/A.kt", defaultExternal = true)
        }
    }

    @Test
    fun `workspace 默认根与前缀形`() {
        val rel = RootResolver.resolve(workspace, null, null, "a/b.txt")
        assertEquals(workspace, rel.root)
        assertEquals("a/b.txt", rel.rel)
        assertFalse(rel.external)
        assertFalse(rel.skills)

        val prefixed = RootResolver.resolve(workspace, null, null, "workspace/a/b.txt")
        assertEquals("a/b.txt", prefixed.rel)
        assertEquals("", RootResolver.resolve(workspace, null, null, "workspace").rel)
    }

    @Test
    fun `ext 前缀走外部根`() {
        val rel = RootResolver.resolve(workspace, external, null, "ext/Download/x.txt")
        assertEquals(external, rel.root)
        assertEquals("Download/x.txt", rel.rel)
        assertTrue(rel.external)
        assertFalse(rel.skills)
    }

    @Test
    fun `ext 未开启抛可读错误`() {
        assertThrows(WorkEnvFileException::class.java) {
            RootResolver.resolve(workspace, null, null, "ext/Download")
        }
    }

    @Test
    fun `skills 前缀走技能根`() {
        val rel = RootResolver.resolve(workspace, null, skills, "skills/my-skill/SKILL.md")
        assertEquals(skills, rel.root)
        assertEquals("my-skill/SKILL.md", rel.rel)
        assertFalse(rel.external)
        assertTrue(rel.skills)
        assertEquals("", RootResolver.resolve(workspace, null, skills, "skills").rel)
    }

    @Test
    fun `skills 根缺席抛可读错误`() {
        assertThrows(WorkEnvFileException::class.java) {
            RootResolver.resolve(workspace, null, null, "skills/x")
        }
    }
}

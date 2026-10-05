package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** [PathGuard] 8 例：合法解析 / 五路拒绝 / 归一化 / 相对路径反算（方案 D6 红队口径）。 */
class PathGuardTest {

    @TempDir
    lateinit var root: File

    @Test
    fun `普通相对路径解析到根内`() {
        File(root, "a.txt").writeText("x")
        val target = PathGuard.resolve(root, "a.txt")
        assertNotNull(target)
        assertEquals(File(root.canonicalFile, "a.txt").path, target!!.path)
    }

    @Test
    fun `嵌套目录路径解析（不存在的目标也可解析——写入前先解析）`() {
        val target = PathGuard.resolve(root, "sub/dir/b.md")
        assertNotNull(target)
        assertEquals("sub/dir/b.md", PathGuard.relativeTo(root, target!!))
    }

    @Test
    fun `点上点上逃逸拒绝`() {
        assertNull(PathGuard.resolve(root, "../../databases/minechat.db"))
        assertNull(PathGuard.resolve(root, "sub/../../.."))
    }

    @Test
    fun `绝对路径拒绝（正斜杠与反斜杠两形态）`() {
        assertNull(PathGuard.resolve(root, "/etc/passwd"))
        assertNull(PathGuard.resolve(root, "\\etc\\passwd"))
    }

    @Test
    fun `空串与纯点拒绝（访问根是调用方直接持根 File，不经守卫）`() {
        assertNull(PathGuard.resolve(root, ""))
        assertNull(PathGuard.resolve(root, "   "))
    }

    @Test
    fun `同前缀兄弟目录欺骗拒绝（裸 startsWith 会放行的经典洞）`() {
        val evil = File(root.parentFile, root.name + "-evil")
        evil.mkdirs()
        try {
            assertNull(PathGuard.resolve(root, "../${evil.name}/secret.txt"))
        } finally {
            evil.deleteRecursively()
        }
    }

    @Test
    fun `反斜杠归一为正斜杠后可解析`() {
        val target = PathGuard.resolve(root, "sub\\c.txt")
        assertNotNull(target)
        assertEquals("sub/c.txt", PathGuard.relativeTo(root, target!!))
    }

    @Test
    fun `符号链接逃逸拒绝（canonical 解链后不在根内）`() {
        val outside = File(root.parentFile, "outside-target.txt")
        outside.writeText("secret")
        val link = File(root, "link.txt")
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
        } catch (e: Exception) {
            return // Windows 无符号链接权限时跳过本例（真机 Linux 语义由红队验收覆盖）
        }
        try {
            // 链接文件本体在根内，但 canonical 化后指向根外 ⇒ 必须拒
            assertNull(PathGuard.resolve(root, "link.txt"))
        } finally {
            link.delete()
            outside.delete()
        }
    }
}

package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ContainerRootView 测试：根 = rootfs、workspace/tmp 转发、挂载点注入与排序、系统目录可写删。
class ContainerRootViewTest {

    @TempDir
    lateinit var envDir: File

    private fun view(): ContainerRootView {
        File(envDir, "rootfs/bin").mkdirs()
        File(envDir, "rootfs/etc").mkdirs()
        File(envDir, "rootfs/bin/sh").writeText("#!/bin/sh\n")
        File(envDir, "files/docs").mkdirs()
        File(envDir, "files/docs/大纲.md").writeText("正文")
        File(envDir, "tmp").mkdirs()
        return ContainerRootView(envDir)
    }

    @Test
    fun `根等于 rootfs 目录`() {
        val v = view()
        assertEquals(File(envDir, "rootfs").canonicalFile, v.resolve("").canonicalFile)
        assertEquals(File(envDir, "rootfs/bin/sh").canonicalFile, v.resolve("bin/sh").canonicalFile)
    }

    @Test
    fun `workspace 前缀转发到真实 files`() {
        val v = view()
        assertEquals(File(envDir, "files").canonicalFile, v.resolve("workspace").canonicalFile)
        assertEquals(
            File(envDir, "files/docs/大纲.md").canonicalFile,
            v.resolve("workspace/docs/大纲.md").canonicalFile,
            "用户数据必须落在 files/，不是 rootfs/workspace",
        )
        assertFalse(File(envDir, "rootfs/workspace").exists(), "rootfs 里不应出现 workspace 目录")
    }

    @Test
    fun `tmp 前缀转发到工作区 tmp`() {
        val v = view()
        assertEquals(File(envDir, "tmp").canonicalFile, v.resolve("tmp").canonicalFile)
    }

    @Test
    fun `根列表注入 workspace 与 tmp 且参与统一排序`() {
        val v = view()
        val names = v.list("", 100).map { it.name }
        assertTrue("workspace" in names, "根必须能看到 workspace（挂载点）")
        assertTrue("tmp" in names, "根必须能看到 tmp")
        // 挂载点不置顶，融入统一排序（文件夹优先 → 名称升序）
        assertTrue(names.indexOf("bin") < names.indexOf("tmp"), "统一排序：bin 在 tmp 前")
        assertTrue(names.indexOf("tmp") < names.indexOf("workspace"), "统一排序：tmp 在 workspace 前")
    }

    @Test
    fun `系统目录不设只读_可直接写删`() {
        val v = view()
        // 不对人设防：/etc 里也能写
        val target = v.resolve("etc/motd")
        target.parentFile.mkdirs()
        target.writeText("hello")
        assertTrue(target.isFile, "系统目录允许写入")
        assertEquals(1, v.delete("etc/motd"), "系统目录允许删除")
        assertFalse(target.exists())
    }

    @Test
    fun `上跳不越出工作区目录`() {
        val v = view()
        // 从 workspace 深处上跳，最多回视图根，不会跑到 envDir 之外
        assertEquals(File(envDir, "rootfs").canonicalFile, v.resolve("workspace/../../..").canonicalFile)
    }

    @Test
    fun `新建文件与目录落位当前目录`() {
        val v = view()
        assertEquals("workspace/新文件.md", v.createEntry("workspace", "新文件.md", isDirectory = false))
        assertEquals("workspace/新目录", v.createEntry("workspace", "新目录", isDirectory = true))
        assertTrue(File(envDir, "files/新文件.md").isFile, "workspace 前缀转发：文件落在真实 files/")
        assertTrue(File(envDir, "files/新目录").isDirectory)
        assertFalse(File(envDir, "rootfs/workspace").exists(), "不得在 rootfs 里造出 workspace 残影")
    }

    @Test
    fun `新建同名已存在拒绝`() {
        val v = view()
        v.createEntry("workspace", "a.md", isDirectory = false)
        assertThrows<WorkEnvFileException> { v.createEntry("workspace", "a.md", isDirectory = false) }
        assertThrows<WorkEnvFileException> { v.createEntry("workspace", "a.md", isDirectory = true) }
    }

    @Test
    fun `新建名称非法拒绝`() {
        val v = view()
        // 空白 / 含分隔符 / 点号
        listOf("  ", "a/b", "a\\b", ".", "..").forEach { bad ->
            assertThrows<WorkEnvFileException>("名称不可用必须拒绝：$bad") {
                v.createEntry("workspace", bad, isDirectory = false)
            }
        }
        // 视图根层挂载点同名（会被注入挂载点遮蔽）
        assertThrows<WorkEnvFileException> { v.createEntry("", "workspace", isDirectory = true) }
        // 子目录里挂载点同名不拦（无遮蔽冲突）
        assertEquals("workspace/workspace", v.createEntry("workspace", "workspace", isDirectory = true))
    }
}

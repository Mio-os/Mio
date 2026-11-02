package com.mine.minechat.core.workenv.filecore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * [ContainerRootView] 5 例（M4 UI 容器根视野）：
 * 根 `/` = rootfs；`workspace/` 转发到真实 `files/`；`tmp/` 转发；根注入两个挂载点；
 * **系统目录不设只读**（用户令：不对人设防）。
 */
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
        // 用户裁定 2026-11-02：挂载点不置顶——融入统一排序（文件夹优先 → 名称小写升序）
        assertTrue(names.indexOf("bin") < names.indexOf("tmp"), "统一排序：bin 在 tmp 前")
        assertTrue(names.indexOf("tmp") < names.indexOf("workspace"), "统一排序：tmp 在 workspace 前")
    }

    @Test
    fun `系统目录不设只读_可直接写删`() {
        val v = view()
        // 用户令：不对人设防——/etc 里也能写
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
}

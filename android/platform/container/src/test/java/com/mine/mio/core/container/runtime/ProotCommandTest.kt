package com.mine.mio.core.container.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ProotCommand argv 纯函数钉形（JVM 零进程）：零虚拟映射、1:1 真实宿主机透传挂载、系统目录缺席、cwd 归一、env 三件套。
class ProotCommandTest {

    @TempDir
    lateinit var dir: File

    private val proot get() = File(dir, "proot/libproot_exec.so")
    private val loader get() = File(dir, "proot/libproot_loader.so")
    private val root get() = File(dir, "containers/e1/rootfs")
    private val workspace get() = File(dir, "projects/demo")
    private val envTmp get() = File(dir, "containers/e1/tmp")
    private val farm get() = File(dir, "bin")
    private val libDir get() = File(dir, "proot")

    @Test
    fun `单发全形态逐段钉死且零虚拟映射`() {
        val argv = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = workspace.absolutePath,
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.oneshotTail(workspace.absolutePath, "ls -la"),
            hostDirExists = { true },
            hostBinds = listOf(workspace),
        )
        val expected = listOf(
            proot.absolutePath, "--kill-on-exit", "--root-id", "--link2symlink",
            "-r", root.absolutePath,
            "-w", workspace.absolutePath,
            "-b", "${envTmp.absolutePath}:/tmp",
            "-b", "${farm.absolutePath}:/opt/mcbin",
            "-b", "${libDir.absolutePath}:${libDir.absolutePath}",
            "-b", "${workspace.absolutePath}:${workspace.absolutePath}",
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/opt/mcbin",
            "TERM=dumb", "LANG=C.UTF-8", "LC_ALL=C.UTF-8",
            "/bin/sh", "-c", "cd -- \"\$1\" && eval \"\$2\"", "mc", workspace.absolutePath, "ls -la",
        )
        assertEquals(expected, argv)
        assertTrue(argv.none { it.endsWith(":/workspace") || it.endsWith(":/ext") })
    }

    @Test
    fun `系统目录缺席不绑`() {
        val argv = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = "/",
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
        )
        assertTrue(argv.none { it == "/dev" || it == "/proc" || it == "/sys" })
        assertEquals(listOf("/bin/sh"), argv.takeLast(1))
        assertEquals(3, argv.count { it == "-b" })
    }

    @Test
    fun `cwd 归一三态`() {
        assertEquals("/", ProotCommand.containerCwd(""))
        assertEquals("/", ProotCommand.containerCwd("   "))
        assertEquals("/etc/apk", ProotCommand.containerCwd("/etc/apk"))
        assertEquals("/sub/dir", ProotCommand.containerCwd("sub/dir"))
        assertEquals("/sub", ProotCommand.containerCwd(" sub/ "))
    }

    @Test
    fun `单发尾部位置参数六段形_脚本文本带字面美元符`() {
        val tail = ProotCommand.oneshotTail("/tmp", "echo hi")
        assertEquals(6, tail.size)
        assertEquals("/bin/sh", tail[0])
        assertEquals("-c", tail[1])
        assertTrue(tail[2].contains("\$1") && tail[2].contains("\$2"))
        assertEquals("mc", tail[3])
        assertEquals("/tmp", tail[4])
        assertEquals("echo hi", tail[5])
    }

    @Test
    fun `env 三件套_ loader 绝对路径且两 tmp 同值`() {
        val env = ProotCommand.env(loader, File(dir, "tmp"))
        assertEquals(3, env.size)
        assertEquals(loader.absolutePath, env["PROOT_LOADER"])
        assertEquals(File(dir, "tmp").absolutePath, env["PROOT_TMP_DIR"])
        assertEquals(File(dir, "tmp").absolutePath, env["TMPDIR"])
    }

    @Test
    fun `技能根在场追加 bind_缺席不绑`() {
        val skills = File(dir, "skills")
        val withSkills = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = "/",
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
            skillsDir = skills,
        )
        assertEquals(4, withSkills.count { it == "-b" })
        val skillsSegment = withSkills.first { it.endsWith(":${ProotCommand.SKILLS_DIR}") }
        assertTrue(skillsSegment.startsWith(skills.absolutePath))

        val without = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = "/",
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
        )
        assertEquals(3, without.count { it == "-b" })
        assertTrue(without.none { it.endsWith(":${ProotCommand.SKILLS_DIR}") })
    }

    @Test
    fun `宿主机同路径挂载追加到 proot argv 且去重并排除保留挂载点`() {
        val shared = File(dir, "storage/emulated/0")
        val argv = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = shared.absolutePath,
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.oneshotTail(shared.absolutePath, "pwd"),
            hostDirExists = { false },
            hostBinds = listOf(workspace, shared, shared, root, libDir),
        )
        assertTrue("${workspace.absolutePath}:${workspace.absolutePath}" in argv)
        assertTrue("${shared.absolutePath}:${shared.absolutePath}" in argv)
        assertEquals(1, argv.count { it == "${shared.absolutePath}:${shared.absolutePath}" })
        assertTrue("${root.absolutePath}:${root.absolutePath}" !in argv)
    }
}

package com.mine.mio.core.workenv.linuxenv

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// ProotCommand argv 纯函数钉形（JVM 零进程）：单发全形态、系统目录缺席、cwd 归一、env 三件套。
class ProotCommandTest {

    @TempDir
    lateinit var dir: File

    private val proot get() = File(dir, "proot/libproot_exec.so")
    private val loader get() = File(dir, "proot/libproot_loader.so")
    private val root get() = File(dir, "rootfs/alpine/root")
    private val files get() = File(dir, "envs/e1/files")
    private val envTmp get() = File(dir, "envs/e1/tmp")
    private val farm get() = File(dir, "bin")
    private val libDir get() = File(dir, "proot")

    @Test
    fun `单发全形态逐段钉死`() {
        val argv = ProotCommand.argv(
            prootExec = proot, rootDir = root, cwd = "/workspace/sub",
            workspaceDir = files, envTmpDir = envTmp, binFarmDir = farm, nativeLibraryDir = libDir,
            tail = ProotCommand.oneshotTail("/workspace/sub", "ls -la"),
            hostDirExists = { true },
        )
        val expected = listOf(
            proot.absolutePath, "--kill-on-exit", "--root-id", "--link2symlink",
            "-r", root.absolutePath,
            "-w", "/workspace/sub",
            "-b", "${files.absolutePath}:/workspace",
            "-b", "${envTmp.absolutePath}:/tmp",
            "-b", "${farm.absolutePath}:/opt/mcbin",
            "-b", "${libDir.absolutePath}:${libDir.absolutePath}",
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "/usr/bin/env", "-i",
            "HOME=/root",
            "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:/opt/mcbin",
            "TERM=dumb", "LANG=C.UTF-8", "LC_ALL=C.UTF-8",
            "/bin/sh", "-c", "cd -- \"\$1\" && eval \"\$2\"", "mc", "/workspace/sub", "ls -la",
        )
        assertEquals(expected, argv)
    }

    @Test
    fun `系统目录缺席不绑`() {
        val argv = ProotCommand.argv(
            prootExec = proot, rootDir = root, cwd = ProotCommand.WORKSPACE_DIR,
            workspaceDir = files, envTmpDir = envTmp, binFarmDir = farm, nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
        )
        assertTrue(argv.none { it == "/dev" || it == "/proc" || it == "/sys" })
        // 会话尾部 = 裸 sh；四固定 bind 一个不少

        assertEquals(listOf("/bin/sh"), argv.takeLast(1))
        assertEquals(4, argv.count { it == "-b" })
    }

    @Test
    fun `cwd 归一三态`() {
        assertEquals("/workspace", ProotCommand.containerCwd(""))
        assertEquals("/workspace", ProotCommand.containerCwd("   "))
        assertEquals("/etc/apk", ProotCommand.containerCwd("/etc/apk"))
        assertEquals("/workspace/sub/dir", ProotCommand.containerCwd("sub/dir"))
        assertEquals("/workspace/sub", ProotCommand.containerCwd(" sub/ "))
    }

    @Test
    fun `单发尾部位置参数六段形_脚本文本带字面美元符`() {
        val tail = ProotCommand.oneshotTail("/workspace", "echo hi")
        assertEquals(6, tail.size)
        assertEquals("/bin/sh", tail[0])
        assertEquals("-c", tail[1])
        // 脚本内 $1/$2 必须是字面文本（展开发生在容器 sh 内）
        assertTrue(tail[2].contains("\$1") && tail[2].contains("\$2"))
        assertEquals("mc", tail[3])
        assertEquals("/workspace", tail[4])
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
    fun `技能根在场追加上下两个 bind_缺席不绑`() {
        val skills = File(dir, "skills")
        // 在场：external 与 skills 各追加一段，bind 数 = 4 固定 + 2
        val withBoth = ProotCommand.argv(
            prootExec = proot, rootDir = root, cwd = ProotCommand.WORKSPACE_DIR,
            workspaceDir = files, envTmpDir = envTmp, binFarmDir = farm, nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
            externalDir = File(dir, "ext"),
            skillsDir = skills,
        )
        assertEquals(6, withBoth.count { it == "-b" })
        val extSegment = withBoth.first { it.endsWith(":${ProotCommand.EXT_DIR}") }
        assertTrue(extSegment.startsWith(File(dir, "ext").absolutePath))
        val skillsSegment = withBoth.first { it.endsWith(":${ProotCommand.SKILLS_DIR}") }
        assertTrue(skillsSegment.startsWith(skills.absolutePath))
        // 缺席 = 零新增段
        val without = ProotCommand.argv(
            prootExec = proot, rootDir = root, cwd = ProotCommand.WORKSPACE_DIR,
            workspaceDir = files, envTmpDir = envTmp, binFarmDir = farm, nativeLibraryDir = libDir,
            tail = ProotCommand.sessionTail(),
            hostDirExists = { false },
        )
        assertEquals(4, without.count { it == "-b" })
        assertTrue(without.none { it.endsWith(":${ProotCommand.SKILLS_DIR}") })
    }

    @Test
    fun `宿主机同路径挂载追加到 proot argv 且去重并排除保留挂载点`() {
        val shared = File(dir, "storage/emulated/0")
        val argv = ProotCommand.argv(
            prootExec = proot,
            rootDir = root,
            cwd = shared.absolutePath,
            workspaceDir = files,
            envTmpDir = envTmp,
            binFarmDir = farm,
            nativeLibraryDir = libDir,
            tail = ProotCommand.oneshotTail(shared.absolutePath, "pwd"),
            hostDirExists = { false },
            externalDir = shared,
            extraHostBinds = listOf(files, shared, shared, root, libDir),
        )
        assertTrue("${files.absolutePath}:${files.absolutePath}" in argv)
        assertTrue("${shared.absolutePath}:${shared.absolutePath}" in argv)
        assertEquals(1, argv.count { it == "${shared.absolutePath}:${shared.absolutePath}" })
        assertTrue("${root.absolutePath}:${root.absolutePath}" !in argv)
    }
}

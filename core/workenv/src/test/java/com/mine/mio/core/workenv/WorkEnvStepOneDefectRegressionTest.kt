package com.mine.mio.core.workenv

import com.mine.mio.core.workenv.env.AndroidNativeShellBackend
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.filecore.PathGuard
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// 保留 Android 原生 Shell 与 PathGuard 核心永久回归：
// 1. Android 原生 Shell 指定不存在的 cwd 明确报错，不静默回退工作区根；
// 2. PathGuard 对已带尾分隔符的根路径（C:\ 与 /）允许子路径且仍防兄弟前缀越界。
class WorkEnvStepOneDefectRegressionTest {

    @Test
    fun androidNativeShellRejectsMissingCwdWithoutFallingBackToRoot(@TempDir temp: File) {
        val workspace = File(temp, "workspace").apply { mkdirs() }
        val fakeShell = File(temp, "fake-sh").apply {
            writeText("#!/bin/sh\n")
            setExecutable(true)
        }
        val androidBackend = AndroidNativeShellBackend(shellPath = fakeShell.absolutePath)
        assertThrows(WorkEnvShellException::class.java) {
            runBlocking {
                androidBackend.execute(
                    ShellExecRequest(
                        envId = "e1",
                        command = "pwd",
                        cwd = "/workspace/missing",
                        cwdFile = null,
                        timeoutMs = 5_000,
                        workspaceDir = workspace,
                        externalDir = null,
                        skillsDir = null,
                    ),
                )
            }
        }
    }

    @Test
    fun pathGuardAllowsChildrenUnderRootWithTrailingSeparator(@TempDir temp: File) {
        val fsRoot = temp.toPath().root.toFile().canonicalFile
        assertTrue(fsRoot.path.endsWith(File.separator), "Expected filesystem root to end with separator: ${fsRoot.path}")
        assertTrue(PathGuard.isInside(fsRoot, fsRoot))
        assertTrue(PathGuard.isInside(fsRoot, temp.canonicalFile))
        assertTrue(PathGuard.isInside(fsRoot, File(temp, "nested/file.txt").canonicalFile))
        assertNotNull(PathGuard.resolve(fsRoot, temp.canonicalFile.relativeTo(fsRoot).path))

        // 同前缀兄弟目录仍必须被拦截
        val appDir = File(temp, "app").apply { mkdirs() }.canonicalFile
        val siblingDir = File(temp, "app2").apply { mkdirs() }.canonicalFile
        assertFalse(PathGuard.isInside(appDir, siblingDir))
    }
}

package com.mine.mio.core.container.env

import com.mine.mio.core.container.runtime.OneShotRunner
import com.mine.mio.core.container.runtime.ShellExecutor
import com.mine.mio.core.container.runtime.ShellResult
import com.mine.mio.core.container.runtime.ContainerShellException
import com.mine.mio.core.container.process.ShellLaunchSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

// Android Proot 后端适配器：完整委托现有 ShellExecutor，零行为漂移
class ProotShellBackend(
    private val executor: ShellExecutor,
    private val availability: (String) -> Boolean,
) : ShellBackend {
    override val id: String = "android_proot"
    override val shellDisplayName: String = "sh (proot)"
    override val supportsContainer: Boolean = true

    override fun isAvailable(envId: String): Boolean = availability(envId)

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec =
        executor.prepareAuthorizedLaunch(
            envId = request.envId,
            command = request.command,
            cwd = request.cwd,
            external = request.externalDir,
            project = request.workspaceDir,
            cwdFile = request.cwdFile,
        )

    override suspend fun execute(request: ShellExecRequest): ShellResult =
        executor.executeAuthorized(
            envId = request.envId,
            command = request.command,
            cwd = request.cwd,
            timeoutMs = request.timeoutMs,
            external = request.externalDir,
            project = request.workspaceDir,
            stdin = request.stdin,
            extraEnv = request.extraEnv,
            cwdFile = request.cwdFile,
        )

    override fun shutdown() = executor.shutdown()
}

// Android 原生 Shell 后端：以应用 UID 执行 /system/bin/sh（Toybox/mksh），无需安装 proot 容器即可开箱运行
class AndroidNativeShellBackend(
    private val shellPath: String = "/system/bin/sh",
) : ShellBackend {

    override val id: String = "android_native"
    override val shellDisplayName: String = "Android sh (Toybox)"
    override val supportsContainer: Boolean = false

    override fun isAvailable(envId: String): Boolean =
        File(shellPath).let { it.isFile && it.canExecute() }

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val shell = File(shellPath)
        if (!shell.isFile || !shell.canExecute()) {
            throw ContainerShellException("Android 原生 Shell 不可用: $shellPath")
        }
        val cwdDir = resolveWorkingDir(request)
        return ShellLaunchSpec(
            argv = listOf(shell.absolutePath, "-c", request.command),
            env = emptyMap(),
            workingDirectory = cwdDir,
            mode = "android_native",
        )
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult = withContext(Dispatchers.IO) {
        val spec = prepareLaunch(request)
        val started = System.currentTimeMillis()
        val outcome = try {
            runInterruptible {
                OneShotRunner.run(
                    argv = spec.argv,
                    env = spec.env + request.extraEnv,
                    timeoutMs = request.timeoutMs,
                    workingDirectory = spec.workingDirectory,
                    stdin = request.stdin,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ContainerShellException("Android 原生 shell 启动失败：${e.message ?: e.javaClass.simpleName}")
        }
        ShellResult(
            exit = outcome.exit,
            output = outcome.output,
            truncated = outcome.truncated,
            timedOut = outcome.timedOut,
            elapsedMs = System.currentTimeMillis() - started,
            mode = spec.mode,
        )
    }

    private fun resolveWorkingDir(request: ShellExecRequest): File = resolveStrictWorkingDir(request)
}

// 宿主机/原生 Shell 共享 cwd 校验：显式指定了不存在的工作目录时直接报错，绝不静默回退工作区根。
private fun resolveStrictWorkingDir(request: ShellExecRequest): File {
    request.cwdFile?.let { dir ->
        if (dir.isDirectory) return dir
        throw ContainerShellException("工作目录不存在: ${request.cwd.ifBlank { dir.path }}")
    }
    if (request.cwd.isNotBlank()) {
        val candidate = File(request.cwd)
        if (candidate.isAbsolute && candidate.isDirectory) return candidate
        throw ContainerShellException("工作目录不存在: ${request.cwd}")
    }
    if (request.workspaceDir.isDirectory) return request.workspaceDir
    throw ContainerShellException("工作目录不存在: ${request.workspaceDir.path}")
}

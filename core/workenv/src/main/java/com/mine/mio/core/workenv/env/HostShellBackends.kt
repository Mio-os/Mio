package com.mine.mio.core.workenv.env

import com.mine.mio.core.workenv.linuxenv.OneShotRunner
import com.mine.mio.core.workenv.linuxenv.ShellExecutor
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ShellLaunchSpec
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
            throw WorkEnvShellException("Android 原生 Shell 不可用: $shellPath")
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
            throw WorkEnvShellException("Android 原生 shell 启动失败：${e.message ?: e.javaClass.simpleName}")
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
        throw WorkEnvShellException("工作目录不存在: ${request.cwd.ifBlank { dir.path }}")
    }
    if (request.cwd.isNotBlank()) {
        val candidate = File(request.cwd)
        if (candidate.isAbsolute && candidate.isDirectory) return candidate
        throw WorkEnvShellException("工作目录不存在: ${request.cwd}")
    }
    if (request.workspaceDir.isDirectory) return request.workspaceDir
    throw WorkEnvShellException("工作目录不存在: ${request.workspaceDir.path}")
}

// Linux 宿主机 Shell 后端：探测 bash → sh，复用 OneShotRunner 统一超时/截断/取消契约
class LinuxHostShellBackend(
    private val locator: HostBinaryLocator = SystemPathBinaryLocator(platformProfile = PlatformWorkEnvProfile.posix()),
    private val preferredShell: File? = null,
) : ShellBackend {

    override val id: String = "linux_host"
    override val supportsContainer: Boolean = false

    private val shellBinary: File? by lazy { resolveShell() }

    override val shellDisplayName: String
        get() = shellBinary?.name ?: "sh"

    override fun isAvailable(envId: String): Boolean = shellBinary != null

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val shell = shellBinary ?: throw WorkEnvShellException("未找到可用的 Linux Shell（bash / sh）")
        val cwdDir = resolveStrictWorkingDir(request)
        return ShellLaunchSpec(
            argv = buildArgv(shell.absolutePath, request.command),
            env = mapOf("PYTHONUNBUFFERED" to "1"),
            workingDirectory = cwdDir,
            mode = "linux_host",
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
            throw WorkEnvShellException("Linux shell 启动失败：${e.message ?: e.javaClass.simpleName}")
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

    private fun resolveShell(): File? {
        preferredShell?.takeIf { it.isFile && it.canExecute() }?.let { return it }
        for (fixed in listOf(File("/bin/bash"), File("/usr/bin/bash"), File("/bin/sh"))) {
            if (fixed.isFile && fixed.canExecute()) return fixed
        }
        return locator.locate("bash") ?: locator.locate("sh")
    }

    companion object {
        fun buildArgv(shellPath: String, command: String): List<String> =
            listOf(shellPath, "-c", command)
    }
}

// Windows 宿主机 Shell 后端：探测 pwsh → powershell → cmd，强制 UTF-8 输出避免中文乱码
class WindowsHostShellBackend(
    private val locator: HostBinaryLocator = SystemPathBinaryLocator(platformProfile = PlatformWorkEnvProfile.windows()),
    private val preferredShell: File? = null,
) : ShellBackend {

    override val id: String = "windows_host"
    override val supportsContainer: Boolean = false

    private val shellBinary: File? by lazy { resolveShell() }

    override val shellDisplayName: String
        get() = when {
            shellBinary?.name.orEmpty().contains("pwsh", ignoreCase = true) -> "PowerShell 7"
            shellBinary?.name.orEmpty().contains("powershell", ignoreCase = true) -> "PowerShell"
            shellBinary != null -> "cmd"
            else -> "PowerShell"
        }

    override fun isAvailable(envId: String): Boolean = shellBinary != null

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val shell = shellBinary ?: throw WorkEnvShellException("未找到可用的 Windows Shell（pwsh / powershell / cmd）")
        val cwdDir = resolveStrictWorkingDir(request)
        return ShellLaunchSpec(
            argv = buildArgv(shell.absolutePath, request.command),
            env = mapOf("PYTHONIOENCODING" to "utf-8", "PYTHONUNBUFFERED" to "1"),
            workingDirectory = cwdDir,
            mode = "windows_host",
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
            throw WorkEnvShellException("Windows shell 启动失败：${e.message ?: e.javaClass.simpleName}")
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

    private fun resolveShell(): File? {
        preferredShell?.takeIf { it.isFile }?.let { return it }
        return locator.locate("pwsh")
            ?: locator.locate("powershell")
            ?: locator.locate("cmd")
            ?: System.getenv("ComSpec")?.let(::File)?.takeIf { it.isFile }
    }

    companion object {
        private const val PS_UTF8_PREFIX =
            "[Console]::InputEncoding = [System.Text.Encoding]::UTF8; " +
                "[Console]::OutputEncoding = [System.Text.Encoding]::UTF8; " +
                "\$OutputEncoding = [System.Text.Encoding]::UTF8; "

        fun buildArgv(shellPath: String, command: String): List<String> {
            val lower = File(shellPath).name.lowercase()
            return if (lower == "cmd.exe" || lower == "cmd") {
                listOf(shellPath, "/d", "/s", "/c", "chcp 65001 >nul && $command")
            } else {
                listOf(shellPath, "-NoProfile", "-NonInteractive", "-Command", PS_UTF8_PREFIX + command)
            }
        }
    }
}

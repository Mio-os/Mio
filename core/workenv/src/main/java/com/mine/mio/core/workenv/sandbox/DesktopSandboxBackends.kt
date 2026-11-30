package com.mine.mio.core.workenv.sandbox

import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.workenv.env.HostBinaryLocator
import com.mine.mio.core.workenv.env.ShellBackend
import com.mine.mio.core.workenv.env.ShellExecRequest
import com.mine.mio.core.workenv.linuxenv.OneShotRunner
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.linuxenv.WorkEnvShellException
import com.mine.mio.core.workenv.process.ShellLaunchSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

// 桌面端 OS 沙箱容器槽位（严格收归 core:workenv 内部按 HostPlatform 分流，等价 Android 的 ProotShellBackend）：
// 默认仍走 nativeBackend；仅显式 target="container" 时进入本层 OS 隔离，:server / :app 零额外配置声明。
object DesktopSandboxFactory {

    fun create(
        platform: HostPlatform,
        nativeBackend: ShellBackend,
        locator: HostBinaryLocator,
        osName: String = System.getProperty("os.name").orEmpty(),
    ): ShellBackend? = when (platform) {
        HostPlatform.ANDROID -> null
        HostPlatform.WINDOWS -> WindowsSandboxShellBackend(nativeBackend)
        HostPlatform.LINUX -> if (osName.contains("Mac", ignoreCase = true)) {
            SeatbeltShellBackend(nativeBackend)
        } else {
            BwrapShellBackend(nativeBackend, locator)
        }
    }
}

internal object SandboxSecurityDefaults {
    // 隔离环境下剥离高敏凭据环境变量，避免子进程越权读取宿主机密钥。
    val SENSITIVE_ENV_VARS: List<String> = listOf(
        "OPENAI_API_KEY",
        "ANTHROPIC_API_KEY",
        "GEMINI_API_KEY",
        "GOOGLE_API_KEY",
        "DEEPSEEK_API_KEY",
        "AWS_ACCESS_KEY_ID",
        "AWS_SECRET_ACCESS_KEY",
        "AWS_SESSION_TOKEN",
        "GITHUB_TOKEN",
        "GH_TOKEN",
        "NPM_TOKEN",
        "MIO_SERVER_TOKEN",
    )

    val SENSITIVE_HOME_DIRS: List<String> = listOf(
        ".ssh",
        ".aws",
        ".gnupg",
        ".kube",
        ".docker",
    )

    fun resolveContainedCwd(request: ShellExecRequest): File {
        val root = request.workspaceDir.canonicalFile
        if (!root.isDirectory) throw WorkEnvShellException("沙箱工作区目录不存在: ${request.workspaceDir.path}")
        val candidate = when {
            request.cwdFile != null -> request.cwdFile.canonicalFile
            request.cwd.isNotBlank() -> {
                val f = File(request.cwd)
                if (f.isAbsolute) f.canonicalFile else File(root, request.cwd).canonicalFile
            }
            else -> root
        }
        if (!candidate.isDirectory) throw WorkEnvShellException("沙箱工作目录不存在: ${candidate.path}")
        val prefix = root.path.trimEnd(File.separatorChar) + File.separatorChar
        if (candidate != root && !candidate.path.startsWith(prefix)) {
            throw WorkEnvShellException("沙箱拒绝越出工作区边界的工作目录: ${candidate.path}")
        }
        return candidate
    }
}

// Linux Bubblewrap（bwrap）OS 沙箱后端：只读挂载根文件系统，仅放行工作区与 /tmp 读写，并隐藏高敏家目录。
class BwrapShellBackend(
    private val nativeBackend: ShellBackend,
    private val locator: HostBinaryLocator,
    private val bwrapOverride: File? = null,
    private val homeDirProvider: () -> File? = { System.getProperty("user.home")?.let(::File) },
) : ShellBackend {

    override val id: String = "linux_bwrap"
    override val shellDisplayName: String = "bwrap 沙箱"
    override val supportsContainer: Boolean = true

    private val bwrapBinary: File? by lazy { resolveBwrap() }

    override fun isAvailable(envId: String): Boolean =
        bwrapBinary != null && nativeBackend.isAvailable(envId)

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val bwrap = bwrapBinary ?: throw WorkEnvShellException("宿主机未安装 bubblewrap (bwrap)，无法启用 Linux OS 沙箱")
        val workspace = request.workspaceDir.canonicalFile
        val cwd = SandboxSecurityDefaults.resolveContainedCwd(request)
        val baseSpec = nativeBackend.prepareLaunch(request.copy(cwdFile = cwd, cwd = cwd.path))
            ?: throw WorkEnvShellException("Linux 原生 Shell 不可用")

        val argv = buildList {
            add(bwrap.absolutePath)
            add("--die-with-parent")
            add("--ro-bind"); add("/"); add("/")
            add("--dev"); add("/dev")
            add("--proc"); add("/proc")
            add("--tmpfs"); add("/tmp")
            add("--bind"); add(workspace.absolutePath); add(workspace.absolutePath)
            val home = homeDirProvider()?.takeIf { it.isDirectory }?.canonicalFile
            if (home != null) {
                val wsPrefix = workspace.path.trimEnd(File.separatorChar) + File.separatorChar
                SandboxSecurityDefaults.SENSITIVE_HOME_DIRS.forEach { rel ->
                    val dir = File(home, rel)
                    if (dir.exists()) {
                        val canon = dir.canonicalFile
                        if (canon != workspace && !canon.path.startsWith(wsPrefix)) {
                            add("--tmpfs"); add(canon.absolutePath)
                        }
                    }
                }
            }
            SandboxSecurityDefaults.SENSITIVE_ENV_VARS.forEach { key ->
                add("--unsetenv"); add(key)
            }
            add("--chdir"); add(cwd.absolutePath)
            add("--")
            addAll(baseSpec.argv)
        }
        return ShellLaunchSpec(
            argv = argv,
            env = baseSpec.env + mapOf("MIO_SANDBOX" to "bwrap", "MIO_SANDBOX_ROOT" to workspace.absolutePath),
            workingDirectory = cwd,
            mode = id,
        )
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult = runSandboxed(request, this)

    private fun resolveBwrap(): File? {
        bwrapOverride?.takeIf { it.isFile && it.canExecute() }?.let { return it }
        for (fixed in listOf(File("/usr/bin/bwrap"), File("/bin/bwrap"))) {
            if (fixed.isFile && fixed.canExecute()) return fixed
        }
        return locator.locate("bwrap")?.takeIf { it.isFile && it.canExecute() }
    }
}

// macOS Seatbelt（sandbox-exec）OS 沙箱后端：仅放行当前工作区与临时目录写入，拒绝读取高敏凭据目录。
class SeatbeltShellBackend(
    private val nativeBackend: ShellBackend,
    private val sandboxExecOverride: File? = null,
    private val homeDirProvider: () -> File? = { System.getProperty("user.home")?.let(::File) },
) : ShellBackend {

    override val id: String = "macos_seatbelt"
    override val shellDisplayName: String = "Seatbelt 沙箱"
    override val supportsContainer: Boolean = true

    private val sandboxExecBinary: File? by lazy {
        sandboxExecOverride?.takeIf { it.isFile && it.canExecute() }
            ?: File("/usr/bin/sandbox-exec").takeIf { it.isFile && it.canExecute() }
    }

    override fun isAvailable(envId: String): Boolean =
        sandboxExecBinary != null && nativeBackend.isAvailable(envId)

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val bin = sandboxExecBinary ?: throw WorkEnvShellException("当前系统缺少 /usr/bin/sandbox-exec，无法启用 macOS Seatbelt 沙箱")
        val workspace = request.workspaceDir.canonicalFile
        val cwd = SandboxSecurityDefaults.resolveContainedCwd(request)
        val baseSpec = nativeBackend.prepareLaunch(request.copy(cwdFile = cwd, cwd = cwd.path))
            ?: throw WorkEnvShellException("Shell 不可用")
        val profile = buildProfile(workspace, homeDirProvider()?.takeIf { it.isDirectory }?.canonicalFile)
        val argv = buildList {
            add(bin.absolutePath)
            add("-p"); add(profile)
            addAll(baseSpec.argv)
        }
        return ShellLaunchSpec(
            argv = argv,
            env = baseSpec.env + mapOf("MIO_SANDBOX" to "seatbelt", "MIO_SANDBOX_ROOT" to workspace.absolutePath),
            workingDirectory = cwd,
            mode = id,
            unsetEnv = baseSpec.unsetEnv + SandboxSecurityDefaults.SENSITIVE_ENV_VARS,
        )
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult = runSandboxed(request, this)

    internal fun buildProfile(workspace: File, home: File?): String = buildString {
        appendLine("(version 1)")
        appendLine("(allow default)")
        appendLine("(deny file-write*)")
        appendLine("(allow file-write* (subpath \"${escapeScheme(workspace.absolutePath)}\") (subpath \"/tmp\") (subpath \"/private/tmp\") (literal \"/dev/null\"))")
        if (home != null) {
            SandboxSecurityDefaults.SENSITIVE_HOME_DIRS.forEach { rel ->
                val target = File(home, rel).absolutePath
                appendLine("(deny file-read* (subpath \"${escapeScheme(target)}\"))")
            }
        }
    }.trimEnd()

    private fun escapeScheme(path: String): String = path.replace("\\", "\\\\").replace("\"", "\\\"")
}

// Windows 受限隔离沙箱后端（免管理员权限纯 JVM 实现）：
// 严格锁死工作目录在工作区内、将 TEMP/TMP 收敛至工作区隔离目录并清洗全部高敏凭据环境变量。
class WindowsSandboxShellBackend(
    private val nativeBackend: ShellBackend,
) : ShellBackend {

    override val id: String = "windows_sandbox"
    override val shellDisplayName: String = "Windows 受限沙箱"
    override val supportsContainer: Boolean = true

    override fun isAvailable(envId: String): Boolean = nativeBackend.isAvailable(envId)

    override fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec {
        val workspace = request.workspaceDir.canonicalFile
        val cwd = SandboxSecurityDefaults.resolveContainedCwd(request)
        val tmpDir = File(workspace, ".mio-sandbox-tmp").apply { mkdirs() }
        val baseSpec = nativeBackend.prepareLaunch(
            request.copy(cwdFile = cwd, cwd = cwd.path),
        ) ?: throw WorkEnvShellException("Windows 原生 Shell 不可用")
        // 凭据清洗在进程环境变量层完成（unsetEnv），同时兼容 pwsh / powershell / cmd.exe，不再拼 PowerShell 命令前缀。
        val sanitizedEnv = baseSpec.env + mapOf(
            "MIO_SANDBOX" to "windows_restricted",
            "MIO_SANDBOX_ROOT" to workspace.absolutePath,
            "TEMP" to tmpDir.absolutePath,
            "TMP" to tmpDir.absolutePath,
        )
        return baseSpec.copy(
            env = sanitizedEnv,
            workingDirectory = cwd,
            mode = id,
            unsetEnv = baseSpec.unsetEnv + SandboxSecurityDefaults.SENSITIVE_ENV_VARS,
        )
    }

    override suspend fun execute(request: ShellExecRequest): ShellResult = runSandboxed(request, this)
}

private suspend fun runSandboxed(request: ShellExecRequest, backend: ShellBackend): ShellResult = withContext(Dispatchers.IO) {
    val spec = backend.prepareLaunch(request)
        ?: throw WorkEnvShellException("沙箱后端 ${backend.id} 无法生成启动规格")
    val started = System.currentTimeMillis()
    val outcome = try {
        runInterruptible {
            OneShotRunner.run(
                argv = spec.argv,
                env = spec.env,
                timeoutMs = request.timeoutMs,
                workingDirectory = spec.workingDirectory,
                unsetEnv = spec.unsetEnv,
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw WorkEnvShellException("沙箱命令启动失败（${backend.id}）：${e.message ?: e.javaClass.simpleName}")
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

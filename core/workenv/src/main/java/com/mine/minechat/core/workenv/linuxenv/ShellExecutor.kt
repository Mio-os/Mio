package com.mine.minechat.core.workenv.linuxenv

import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.workenv.probe.BinaryLocator
import com.mine.minechat.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 门面执行结果（§3.4）：timedOut = 超时也是结果不是异常——部分输出对模型自纠有价值，「❌ 命令超时」文案归工具层拼。 */
data class ShellResult(
    val exit: Int,
    val output: String,
    val truncated: Boolean,
    val timedOut: Boolean,
    val elapsedMs: Long,
    /** 形态尾注 `session`|`oneshot`（工具结果行消费，§3.6）。 */
    val mode: String,
)

/** shell 基建失败（工作区不在/rootfs 未装或损坏/proot 缺席）；消息 = 可读中文**不带 ❌ 前缀**（前缀归工具层，M1 WorkEnvFileException 同口径）。 */
class WorkEnvShellException(message: String) : RuntimeException(message)

/**
 * 执行链门面（M2方案 §3.4）：`execute(envId, command, cwd, timeoutSeconds)`。
 * 前置检查（工作区在盘 / rootfs Installed / proot 两件套在场可执行）→ 幂等准备
 * （[HostBinFarm] 三链接 + [RootfsPatcher] 五修——MR 每次 exec 前跑同款）→
 * [ShellSessionManager] 会话优先、坏则降级单发 → [ShellResult]。
 * **shell 只走 proot 容器**（模块铁律：无 proot 时与 app 同 UID 堵不住）⇒
 * 前置不过一律抛 [WorkEnvShellException] 可读消息，绝无裸跑宿主的旁路。
 */
class ShellExecutor(
    private val baseDir: File,
    private val locator: BinaryLocator,
    private val store: WorkEnvStore,
    private val abiProvider: () -> String,
    private val specProvider: (String) -> RootfsImageSpec? = RootfsRegistry::specFor,
) {

    private val farmDir = File(baseDir, BIN_DIR_NAME)
    private val farm = HostBinFarm(farmDir, locator)
    private val manager = ShellSessionManager()

    /** 执行一条容器内命令；cwd = 容器绝对路径或相对 /workspace（空缺省 /workspace）。 */
    suspend fun execute(
        envId: String,
        command: String,
        cwd: String = "",
        timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    ): ShellResult = withContext(Dispatchers.IO) {
        val prep = prepare(envId, cwd)
        manager.execute(
            envId = envId,
            command = command,
            timeoutMs = timeoutSeconds * 1000L,
            sessionBuilder = { buildSession(prep) },
            oneShot = { cmd, timeoutMs -> runOneShot(prep, cmd, timeoutMs) },
        )
    }

    /** 收割全部常驻会话（app 生命周期收口；幂等）。 */
    fun shutdown() = manager.shutdown()

    // ---- 前置与准备 ----

    /** 一次性执行上下文（前置全过、目录全就位；会话/单发两形态 argv 同源同 bind）。 */
    private class Prep(
        val rootDir: File,
        val workspaceDir: File,
        val envTmpDir: File,
        val prootExec: File,
        val prootLoader: File,
        val tmpDir: File,
        val cwd: String,
    )

    private fun prepare(envId: String, rawCwd: String): Prep {
        val workspace = store.filesDirFor(envId)
        if (workspace == null || !workspace.isDirectory) {
            throw WorkEnvShellException("工作环境不存在或已删除，请重新绑定")
        }
        val abi = abiProvider()
        val imageId = when (val status = RootfsDoctor.check(baseDir, specProvider(abi), abi)) {
            is LinuxEnvStatus.Installed -> status.image.imageId
            LinuxEnvStatus.NotInstalled ->
                throw WorkEnvShellException("Linux 环境未安装（请到 工作环境 → Linux 环境 安装）")
            is LinuxEnvStatus.Broken ->
                throw WorkEnvShellException("镜像已损坏，请重装（${status.reason}）")
            is LinuxEnvStatus.Downloading, is LinuxEnvStatus.Extracting ->
                throw WorkEnvShellException("镜像正在安装中，请稍候再执行命令")
        }
        val prootExec = locator.locate(PROOT_EXEC_TOOL)
            ?: throw WorkEnvShellException("proot 不可用（本机限制）")
        val prootLoader = locator.locate(PROOT_LOADER_TOOL)
            ?: throw WorkEnvShellException("proot 不可用（本机限制）")
        val rootDir = RootfsDoctor.rootTree(baseDir, imageId)
        val envTmpDir = File(workspace.parentFile, ENV_TMP_NAME).apply { mkdirs() }
        val tmpDir = File(baseDir, TMP_DIR_NAME).apply { mkdirs() }
        farm.ensure()
        RootfsPatcher.patch(rootDir)
        return Prep(rootDir, workspace, envTmpDir, prootExec, prootLoader, tmpDir, ProotCommand.containerCwd(rawCwd))
    }

    // ---- 两形态执行 ----

    private fun buildSession(prep: Prep): CommandSession? = try {
        ShellSession(argv(prep, ProotCommand.sessionTail()), env(prep))
    } catch (e: Exception) {
        null
    }

    private fun runOneShot(prep: Prep, command: String, timeoutMs: Long): ShellResult {
        val started = System.currentTimeMillis()
        val outcome = OneShotRunner.run(
            argv = argv(prep, ProotCommand.oneshotTail(prep.cwd, command)),
            env = env(prep),
            timeoutMs = timeoutMs,
        )
        return ShellResult(
            exit = outcome.exit,
            output = outcome.output,
            truncated = outcome.truncated,
            timedOut = outcome.timedOut,
            elapsedMs = System.currentTimeMillis() - started,
            mode = MODE_ONESHOT,
        )
    }

    private fun argv(prep: Prep, tail: List<String>): List<String> = ProotCommand.argv(
        prootExec = prep.prootExec,
        rootDir = prep.rootDir,
        cwd = prep.cwd,
        workspaceDir = prep.workspaceDir,
        envTmpDir = prep.envTmpDir,
        binFarmDir = farmDir,
        nativeLibraryDir = locator.nativeLibraryDir,
        tail = tail,
    )

    private fun env(prep: Prep): Map<String, String> = ProotCommand.env(prep.prootLoader, prep.tmpDir)

    companion object {
        const val MODE_SESSION = "session"
        const val MODE_ONESHOT = "oneshot"
        const val DEFAULT_TIMEOUT_SECONDS = 30
        private const val BIN_DIR_NAME = "bin"
        private const val ENV_TMP_NAME = "tmp"
        private const val TMP_DIR_NAME = "tmp"
        private const val PROOT_EXEC_TOOL = "proot_exec"
        private const val PROOT_LOADER_TOOL = "proot_loader"
    }
}

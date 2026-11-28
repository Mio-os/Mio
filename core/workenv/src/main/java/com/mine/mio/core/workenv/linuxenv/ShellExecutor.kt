package com.mine.mio.core.workenv.linuxenv

import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.workenv.probe.BinaryLocator
import com.mine.mio.core.workenv.store.WorkEnvStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

// 门面执行结果：timedOut = 超时也是结果不是异常（部分输出对模型自纠有价值）
data class ShellResult(
    val exit: Int,
    val output: String,
    val truncated: Boolean,
    val timedOut: Boolean,
    val elapsedMs: Long,
    // 形态尾注 session|oneshot（工具结果行消费）
    val mode: String,
)

// shell 基建失败（工作区不在/容器未装或损坏/proot 缺席）；消息 = 可读中文，不带 ❌ 前缀（前缀归工具层）
class WorkEnvShellException(message: String) : RuntimeException(message)

// 执行链门面：容器 = 本区 envs/<envId>/rootfs/（Doctor 判 Installed；会话键 = envId）。
// 前置检查 → 幂等准备（宿主工具链接 + 五修）→ 会话优先、坏则降级单发。shell 只走 proot 容器，
// 前置不过一律抛可读异常，绝无裸跑宿主的旁路。
class ShellExecutor(
    private val baseDir: File,
    private val locator: BinaryLocator,
    private val store: WorkEnvStore,
    private val abiProvider: () -> String,
    // /workspace 固定挂载本区私有文件根；外部根挂 /ext（未开启 = null）；技能根挂 /skills（全局，null = 不挂）
    private val workspaceRoot: (String) -> File? = { store.filesDirFor(it) },
    private val externalRoot: (String) -> File? = { null },
    private val skillsRoot: () -> File? = { null },
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        java.nio.file.Files.createSymbolicLink(java.nio.file.Path.of(l), java.nio.file.Path.of(t))
    },
) {

    private val farmDir = File(baseDir, BIN_DIR_NAME)
    private val farm = HostBinFarm(farmDir, locator, symlinker)
    private val manager = ShellSessionManager()

    // 执行一条容器内命令；cwd = 容器内绝对路径或相对 /workspace（空缺省 /workspace）
    suspend fun execute(
        envId: String,
        command: String,
        cwd: String = "",
        timeoutSeconds: Int = DEFAULT_TIMEOUT_SECONDS,
    ): ShellResult = withContext(Dispatchers.IO) {
        val prep = prepare(envId, cwd)
        manager.execute(
            sessionKey = prep.envId,
            command = command,
            timeoutMs = timeoutSeconds * 1000L,
            sessionBuilder = { buildSession(prep) },
            oneShot = { cmd, timeoutMs -> runOneShot(prep, cmd, timeoutMs) },
        )
    }

    // 独立通道执行（后台作业）：不占会话锁、不建常驻会话，直接单发跑；
    // 与 execute 共用同一前置检查与 argv/env
    suspend fun executeDetached(
        envId: String,
        command: String,
        cwd: String = "",
        timeoutMs: Long = DEFAULT_TIMEOUT_SECONDS * 1000L,
    ): ShellResult = withContext(Dispatchers.IO) {
        val prep = prepare(envId, cwd)
        runOneShot(prep, command, timeoutMs)
    }

    // 会话权限调用使用独立进程和已核准的挂载，避免继承其他会话的 shell 状态。
    suspend fun executeAuthorized(
        envId: String,
        command: String,
        cwd: String,
        timeoutMs: Long,
        external: File?,
        project: File,
    ): ShellResult = withContext(Dispatchers.IO) {
        runOneShot(prepare(envId, cwd, external, project), command, timeoutMs)
    }

    // 收割全部常驻会话（app 生命周期收口；幂等）
    fun shutdown() = manager.shutdown()

    // ---- 前置与准备 ----

    // 一次性执行上下文（前置全过、目录全就位；会话/单发两形态 argv 同源同 bind）
    private class Prep(
        val envId: String,
        val imageId: String,
        val rootDir: File,
        val workspaceDir: File,
        val envTmpDir: File,
        val prootExec: File,
        val prootLoader: File,
        val tmpDir: File,
        val cwd: String,
        val externalDir: File?,
        val skillsDir: File?,
    )

    private fun prepare(
        envId: String,
        rawCwd: String,
        external: File? = externalRoot(envId),
        workspace: File? = workspaceRoot(envId),
    ): Prep {
        if (workspace == null || !workspace.isDirectory || !workspace.canRead()) {
            throw WorkEnvShellException("工作环境不存在或已删除、扩展目录不可访问，或全文件权限已撤销，请检查工作区配置")
        }
        val envDir = store.envDirFor(envId)
            ?: throw WorkEnvShellException("工作环境不存在或已删除，请重新绑定")
        val imageId = when (val status = RootfsDoctor.check(envDir)) {
            is LinuxEnvStatus.Installed -> status.image.imageId
            LinuxEnvStatus.NotInstalled ->
                throw WorkEnvShellException("容器未安装（请到工作区详情 → 配置 → 安装容器）")
            is LinuxEnvStatus.Broken ->
                throw WorkEnvShellException("容器已损坏，请重装（${status.reason}）")
            is LinuxEnvStatus.Downloading, is LinuxEnvStatus.Extracting ->
                throw WorkEnvShellException("容器正在安装中，请稍候再执行命令")
        }
        val prootExec = locator.locate(PROOT_EXEC_TOOL)
            ?: throw WorkEnvShellException("proot 不可用（本机限制）")
        val prootLoader = locator.locate(PROOT_LOADER_TOOL)
            ?: throw WorkEnvShellException("proot 不可用（本机限制）")
        val rootDir = RootfsDoctor.envRootTree(envDir)
        // tmp 永远住工作区自己的 env 目录
        val envTmpDir = File(envDir, ENV_TMP_NAME).apply { mkdirs() }
        val tmpDir = File(baseDir, TMP_DIR_NAME).apply { mkdirs() }
        farm.ensure()
        RootfsPatcher.patch(rootDir)
        return Prep(envId, imageId, rootDir, workspace, envTmpDir, prootExec, prootLoader, tmpDir, ProotCommand.containerCwd(rawCwd), external, skillsRoot())
    }

    // ---- 两形态执行 ----

    private fun buildSession(prep: Prep): CommandSession? = try {
        ShellSession(argv(prep, ProotCommand.sessionTail()), env(prep))
    } catch (e: Exception) {
        null
    }

    // 单发执行（会话路径经 Manager 的 oneShot 回调进来；后台作业走 executeDetached）：
    // 阻塞叶子包 runInterruptible——协程取消（用户按停止）→ 线程中断 → OneShotRunner
    // 的 InterruptedException 分支杀进程上抛 → 收敛为 CancellationException，命令不再跑到超时。
    private suspend fun runOneShot(prep: Prep, command: String, timeoutMs: Long): ShellResult {
        val started = System.currentTimeMillis()
        val outcome = runInterruptible {
            OneShotRunner.run(
                argv = argv(prep, ProotCommand.oneshotTail(prep.cwd, command)),
                env = env(prep),
                timeoutMs = timeoutMs,
            )
        }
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
        externalDir = prep.externalDir,
        skillsDir = prep.skillsDir,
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

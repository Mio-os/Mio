package com.mine.mio.core.container.runtime

import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.container.filecore.PathGuard
import com.mine.mio.core.container.probe.BinaryLocator
import com.mine.mio.core.container.process.ShellLaunchSpec
import com.mine.mio.core.container.store.ContainerStore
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
class ContainerShellException(message: String) : RuntimeException(message)

// 执行链门面：容器 = 本区 containers/<envId>/rootfs/（Doctor 判 Installed；会话键 = envId）。
// 前置检查 → 幂等准备（宿主工具链接 + 五修）→ 会话优先、坏则降级单发。shell 只走 proot 容器，
// 前置不过一律抛可读异常，绝无裸跑宿主的旁路。
// runtimeDir 与容器存储目录（containers/）物理分离，承载宿主 bin 农场与 PROOT_TMP_DIR，不污染容器目录。
class ShellExecutor(
    private val runtimeDir: File,
    private val locator: BinaryLocator,
    private val store: ContainerStore,
    private val abiProvider: () -> String,
    // /workspace 固定挂载本区私有文件根；外部根挂 /ext（未开启 = null）；技能根挂 /skills（全局，null = 不挂）
    private val workspaceRoot: (String) -> File? = { store.filesDirFor(it) },
    private val externalRoot: (String) -> File? = { null },
    private val skillsRoot: () -> File? = { null },
    private val symlinker: (target: String, link: String) -> Unit = { t, l ->
        java.nio.file.Files.createSymbolicLink(java.nio.file.Paths.get(l), java.nio.file.Paths.get(t))
    },
) {

    private val farmDir = File(runtimeDir, BIN_DIR_NAME)
    private val farm = HostBinFarm(farmDir, locator, symlinker)

    // 产出 proot 容器直写启动规格（前置核对容器、挂载、工具农场与五修），供 ProcessSessionManager 启动受管进程。
    // 当 sandboxStrict=true 时，彻底剥离共享外部存储（/sdcard）与外部技能挂载，仅锁死容器/沙箱目录本身。
    fun prepareAuthorizedLaunch(
        envId: String,
        command: String,
        cwd: String,
        external: File?,
        project: File,
        cwdFile: File? = null,
        sandboxStrict: Boolean = false,
        allowNetwork: Boolean = true,
    ): ShellLaunchSpec {
        val prep = prepare(envId, cwd, external, project, cwdFile, sandboxStrict, allowNetwork)
        return ShellLaunchSpec(
            argv = argv(prep, ProotCommand.oneshotTail(prep.cwd, command)),
            env = env(prep),
            workingDirectory = null,
            mode = MODE_PROOT,
        )
    }

    // 会话权限调用使用独立进程和已核准的挂载，避免继承其他会话的 shell 状态。
    suspend fun executeAuthorized(
        envId: String,
        command: String,
        cwd: String,
        timeoutMs: Long,
        external: File?,
        project: File,
        stdin: String? = null,
        extraEnv: Map<String, String> = emptyMap(),
        cwdFile: File? = null,
    ): ShellResult = withContext(Dispatchers.IO) {
        runOneShot(prepare(envId, cwd, external, project, cwdFile), command, timeoutMs, stdin, extraEnv)
    }

    fun shutdown() = Unit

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
        val extraHostBinds: List<File>,
        val offlineResolvFile: File?,
    )

    private fun prepare(
        envId: String,
        rawCwd: String,
        external: File? = externalRoot(envId),
        workspace: File? = workspaceRoot(envId),
        cwdFile: File? = null,
        sandboxStrict: Boolean = false,
        allowNetwork: Boolean = true,
    ): Prep {
        if (workspace == null || !workspace.isDirectory || !workspace.canRead()) {
            throw ContainerShellException("工作目录不存在或无访问权限，请检查工作区目录配置或系统文件权限")
        }
        val envDir = envId.takeIf { it.isNotBlank() }?.let { store.envDirFor(it) }
            ?.takeIf { File(it, com.mine.mio.core.container.store.ContainerMetaIo.META_FILE_NAME).isFile }
            ?: throw ContainerShellException("未绑定 Linux 容器或容器已删除，请先在「绑定」页选择 Linux 容器")
        val imageId = when (val status = RootfsDoctor.check(envDir)) {
            is ContainerRuntimeStatus.Installed -> status.image.imageId
            ContainerRuntimeStatus.NotInstalled ->
                throw ContainerShellException("容器未安装（请到设置 → Linux 容器 → 选择对应容器安装）")
            is ContainerRuntimeStatus.Broken ->
                throw ContainerShellException("容器已损坏，请重装（${status.reason}）")
            is ContainerRuntimeStatus.Downloading, is ContainerRuntimeStatus.Extracting ->
                throw ContainerShellException("容器正在安装中，请稍候再执行命令")
        }
        val prootExec = locator.locate(PROOT_EXEC_TOOL)
            ?: throw ContainerShellException("proot 不可用（本机限制）")
        val prootLoader = locator.locate(PROOT_LOADER_TOOL)
            ?: throw ContainerShellException("proot 不可用（本机限制）")
        val rootDir = RootfsDoctor.envRootTree(envDir)
        // 容器内 /tmp 落在本工作环境独立目录下，多容器互不干扰
        val envTmpDir = File(envDir, ENV_TMP_NAME).apply { mkdirs() }
        val tmpDir = File(runtimeDir, TMP_DIR_NAME).apply { mkdirs() }
        farm.ensure()
        RootfsPatcher.patch(rootDir)
        val effectiveExternal = if (sandboxStrict) null else external
        val skills = if (sandboxStrict) null else skillsRoot()
        val effectiveCwdFile = if (sandboxStrict && cwdFile != null) {
            val wsCanon = runCatching { workspace.canonicalFile }.getOrDefault(workspace)
            val cwdCanon = runCatching { cwdFile.canonicalFile }.getOrNull()
            if (cwdCanon != null && (cwdCanon == wsCanon || PathGuard.isInside(wsCanon, cwdCanon))) {
                cwdCanon
            } else {
                throw ContainerShellException("严格沙箱模式拒绝越出沙箱根目录的工作目录：${cwdFile.path}")
            }
        } else {
            cwdFile
        }
        val hostBinds = collectHostBinds(rootDir, workspace, effectiveExternal, skills, effectiveCwdFile)
        val effectiveCwd = resolveEffectiveCwd(rawCwd, workspace, effectiveCwdFile, hostBinds)
        // Fail-Closed：Android 非 Root PRoot 共享宿主机网络命名空间且不拦直连 IP，
        // 严禁仅靠挂载 /etc/resolv.conf 伪装为“已物理断网”；请求断网时直接诚实拒绝。
        if (!allowNetwork) {
            throw ContainerShellException(
                "Android 非 Root PRoot 无法提供内核级网络命名空间断网隔离（Fail-Closed 已拒绝 sandboxNetwork=deny）。" +
                    "如需在严格沙箱中运行容器命令，请将 sandboxNetwork 设为 inherit。",
            )
        }
        val offlineResolvFile: File? = null
        return Prep(
            envId = envId,
            imageId = imageId,
            rootDir = rootDir,
            workspaceDir = workspace,
            envTmpDir = envTmpDir,
            prootExec = prootExec,
            prootLoader = prootLoader,
            tmpDir = tmpDir,
            cwd = effectiveCwd,
            externalDir = effectiveExternal,
            skillsDir = skills,
            extraHostBinds = hostBinds,
            offlineResolvFile = offlineResolvFile,
        )
    }

    private fun collectHostBinds(
        rootDir: File,
        workspace: File,
        external: File?,
        skills: File?,
        cwdFile: File?,
    ): List<File> = buildList {
        val rootCanon = runCatching { rootDir.canonicalFile }.getOrDefault(rootDir)
        fun addIfMountable(dir: File?) {
            val canon = runCatching { dir?.canonicalFile }.getOrNull() ?: return
            if (!canon.isDirectory) return
            if (canon == rootCanon || PathGuard.isInside(rootCanon, canon)) return
            if (none { it == canon }) add(canon)
        }
        addIfMountable(workspace)
        addIfMountable(external)
        addIfMountable(skills)
        if (cwdFile != null) {
            val cwdCanon = runCatching { cwdFile.canonicalFile }.getOrNull()
            if (cwdCanon != null && none { PathGuard.isInside(it, cwdCanon) }) {
                addIfMountable(cwdCanon)
            }
        }
    }

    private fun resolveEffectiveCwd(
        rawCwd: String,
        workspace: File,
        cwdFile: File?,
        hostBinds: List<File>,
    ): String {
        val cwdCanon = runCatching { cwdFile?.canonicalFile }.getOrNull()
        if (cwdCanon != null && cwdCanon.isDirectory && hostBinds.any { PathGuard.isInside(it, cwdCanon) }) {
            return cwdCanon.path.replace('\\', '/')
        }
        val trimmed = rawCwd.trim()
        if (trimmed.isNotEmpty() && trimmed.startsWith("/")) {
            return trimmed
        }
        val wsCanon = runCatching { workspace.canonicalFile }.getOrDefault(workspace)
        return wsCanon.path.replace('\\', '/')
    }

    // 单发执行（保留供直接 executeAuthorized 调用）；阻塞叶子包 runInterruptible
    private suspend fun runOneShot(
        prep: Prep,
        command: String,
        timeoutMs: Long,
        stdin: String? = null,
        extraEnv: Map<String, String> = emptyMap(),
    ): ShellResult {
        val started = System.currentTimeMillis()
        val outcome = runInterruptible {
            OneShotRunner.run(
                argv = argv(prep, ProotCommand.oneshotTail(prep.cwd, command)),
                env = env(prep) + extraEnv,
                timeoutMs = timeoutMs,
                stdin = stdin,
            )
        }
        return ShellResult(
            exit = outcome.exit,
            output = outcome.output,
            truncated = outcome.truncated,
            timedOut = outcome.timedOut,
            elapsedMs = System.currentTimeMillis() - started,
            mode = MODE_PROOT,
        )
    }

    private fun argv(prep: Prep, tail: List<String>): List<String> = ProotCommand.argv(
        prootExec = prep.prootExec,
        rootDir = prep.rootDir,
        cwd = prep.cwd,
        envTmpDir = prep.envTmpDir,
        binFarmDir = farmDir,
        nativeLibraryDir = locator.nativeLibraryDir,
        tail = tail,
        skillsDir = prep.skillsDir,
        hostBinds = prep.extraHostBinds,
        offlineResolvFile = prep.offlineResolvFile,
    )

    private fun env(prep: Prep): Map<String, String> = ProotCommand.env(prep.prootLoader, prep.tmpDir)

    companion object {
        const val MODE_PROOT = "proot"
        const val MODE_ONESHOT = "oneshot"
        const val DEFAULT_TIMEOUT_SECONDS = 30
        private const val BIN_DIR_NAME = "bin"
        private const val ENV_TMP_NAME = "tmp"
        private const val TMP_DIR_NAME = "tmp"
        private const val PROOT_EXEC_TOOL = "proot_exec"
        private const val PROOT_LOADER_TOOL = "proot_loader"
    }
}

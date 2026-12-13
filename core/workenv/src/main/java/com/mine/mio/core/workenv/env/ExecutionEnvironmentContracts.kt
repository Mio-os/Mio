package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.AndroidPrivilegeStatus
import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.workenv.linuxenv.ShellResult
import com.mine.mio.core.workenv.process.ShellLaunchSpec
import java.io.File

// 统一路径解析结果：文件八件套与工作区上下文共用，屏蔽容器挂载与宿主机路径差异
data class ResolvedPath(
    val root: File,
    val rel: String,
    val prefix: String,
    val skills: Boolean = false,
)

// ① 路径策略端口：按环境形态（容器挂载树 vs 宿主机真实目录/盘符）分流路径解析与目录校验
interface EnvironmentPathPolicy {
    val defaultCwd: String
    fun isExplicit(raw: String): Boolean
    fun resolve(cwd: String, raw: String): ResolvedPath
    fun directory(raw: String): Pair<String, File>?
    fun target(path: ResolvedPath): File?
    fun prefix(entry: WorkEnvFileEntry, resolved: ResolvedPath): WorkEnvFileEntry
    fun resolveShellCwd(cwd: String, cwdFile: File?, raw: String?): Pair<String, File?>
}

// 用户侧文件浏览视图端口（WorkEnvFileRepository 底层分流：容器根视图 vs 宿主机目录视图）
interface EnvironmentRootView {
    fun list(relPath: String, maxEntries: Int): List<WorkEnvFileEntry>
    fun exportTo(relPath: String, dest: File): Boolean
    fun readText(relPath: String, maxBytes: Int): WorkEnvFileText
    fun openWindowed(relPath: String): WindowedTextSource
    fun importBytes(relDir: String, name: String, bytes: ByteArray): String
    fun createEntry(relDir: String, name: String, isDirectory: Boolean): String
    fun delete(relPath: String): Int
    fun writeText(relPath: String, content: String, encoding: TextEncoding = TextEncoding.Utf8)
}

// Shell 执行目标：auto 按平台与配置默认轨分流；native 应用/宿主机原生；container 容器；adb Shizuku (uid 2000)；root 超级用户 (uid 0)
enum class ShellTarget(val wire: String) {
    AUTO("auto"),
    NATIVE("native"),
    CONTAINER("container"),
    ADB("adb"),
    ROOT("root");

    companion object {
        fun parse(raw: String?): ShellTarget? = when (raw?.trim()?.lowercase()) {
            null, "", "auto" -> AUTO
            "native" -> NATIVE
            "container" -> CONTAINER
            "adb" -> ADB
            "root" -> ROOT
            else -> null
        }
    }
}

// ② 命令执行请求与后端端口：同步 Shell 与后台作业统一走此端口分流
data class ShellExecRequest(
    val envId: String,
    val command: String,
    val cwd: String,
    val cwdFile: File?,
    val timeoutMs: Long,
    val workspaceDir: File,
    val externalDir: File?,
    val skillsDir: File?,
    val allowHostDirect: Boolean = false,
    val target: ShellTarget = ShellTarget.AUTO,
    val stdin: String? = null,
    val extraEnv: Map<String, String> = emptyMap(),
)

interface ShellBackend {
    val id: String
    val shellDisplayName: String
    val supportsContainer: Boolean
    fun isAvailable(envId: String): Boolean
    suspend fun execute(request: ShellExecRequest): ShellResult
    // 产出底层直写日志启动规格；返回 null 时回退 execute 单发路径（供纯假件单测兼容）。
    fun prepareLaunch(request: ShellExecRequest): ShellLaunchSpec? = null
    fun shutdown() = Unit
}

// ③ 二进制定位端口：Android 查 nativeLibraryDir lib*.so，桌面/服务器查系统 PATH
interface HostBinaryLocator {
    fun locate(tool: String): File?
    val ripgrep: File? get() = locate("rg")
    val toybox: File? get() = null
}

// ④ 宿主机存储与授权网关端口：Android 查全文件访问权限，桌面/服务器直接按目录能力判定
interface HostStorageGateway {
    fun isHostAccessGranted(): Boolean
    fun defaultSharedRoot(): File?
    fun deniedReason(): String
}

// ⑤ Android 三层特权网关端口（纯 JVM 契约）：由 core:workenv-android 实现并注入
interface HostPrivilegeGateway {
    fun configuredTier(): AndroidPrivilegeTier
    fun defaultShellTrack(): AndroidPrivilegeTier
    fun effectiveTier(): AndroidPrivilegeTier
    fun isAdbReady(): Boolean
    fun isRootReady(): Boolean
    fun currentStatus(): AndroidPrivilegeStatus
}

// 当前环境的自描述快照：供工具描述、审批文案与 {{executionEnvironment}} 宏动态消费
data class EnvironmentDescriptor(
    val osName: String,
    val shellName: String,
    val kind: WorkEnvKind,
    val defaultCwd: String,
    val supportsContainer: Boolean,
    val exposeNativeShell: Boolean,
    val rootHint: String,
    val shellToolSummary: String,
    val bgToolSummary: String,
)

// 平台级工作环境档案：宿主装配期注入一次，决定默认形态与平台能力
data class PlatformWorkEnvProfile(
    val osName: String,
    val abi: String,
    val defaultKind: WorkEnvKind,
    val supportsContainer: Boolean,
    val exposeSeparateNativeShell: Boolean,
    val nativeShellBinary: String = "/system/bin/sh",
) {
    fun defaultDescriptor(defaultCwd: String): EnvironmentDescriptor =
        if (osName.equals("Android", ignoreCase = true)) {
            EnvironmentDescriptor(
                osName = osName,
                shellName = "sh",
                kind = defaultKind,
                defaultCwd = defaultCwd,
                supportsContainer = supportsContainer,
                exposeNativeShell = exposeSeparateNativeShell,
                rootHint = "当前工作目录为 $defaultCwd；未绑定工作区或已开启拓展时可操作手机存储，skills/ 前缀指向全局技能目录",
                shellToolSummary = "在工作环境中执行 shell 命令（支持同步、后台与常驻模式）。" +
                    "读写/搜索/修改文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch，不要用 shell 跑 cat/grep/sed。" +
                    "默认走 Android 原生 /system/bin/sh；如需完整 Linux 工具链（git/python/apk 等）或隔离环境，请指定 target=\"container\" 进入 proot 容器。" +
                    "前台等待 wait_seconds（默认 30s）未完成时自动转后台不杀进程并返回 process_id，随后用 workenv_process 读日志/发 stdin/停止。" +
                    "禁止前台 sleep >= 25 秒空等；审批按会话权限档位执行。",
                bgToolSummary = "专管本会话通过 workenv_shell 启动的终端进程（list 列表 / read 实时读日志 / input 发送 stdin 或 Ctrl+C / stop 终止进程树）。" +
                    "需要看终端实时输出或向运行中命令输入内容时优先用本工具；查看 MCP/生图/生视频等跨类型后台总账请用 job_list/job_output。",
            )
        } else {
            val isWin = osName.startsWith("Windows", ignoreCase = true)
            val shellLabel = if (isWin) "PowerShell/cmd" else "bash/sh"
            val winChainHint = if (isWin) "（Windows PowerShell 5.1 不支持 &&/|| 串联，多条命令请用 ; 分隔）" else ""
            EnvironmentDescriptor(
                osName = osName,
                shellName = shellLabel,
                kind = defaultKind,
                defaultCwd = defaultCwd,
                supportsContainer = supportsContainer,
                exposeNativeShell = false,
                rootHint = "默认操作当前工作区宿主机目录（未绑定工作区时使用内置默认目录；宿主机直通模式支持绝对路径），skills/ 前缀指向全局技能目录",
                shellToolSummary = "在当前 $osName 工作环境中执行 $shellLabel 命令$winChainHint（支持同步、后台与常驻模式）。" +
                    "读写/搜索/修改文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch，不要用 shell 跑 cat/grep/sed。" +
                    "默认走 $osName 原生环境；运行不信任脚本或需要 OS 沙箱隔离（bwrap/sandbox-exec/Windows 沙箱）时，请指定 target=\"container\"。" +
                    "前台等待 wait_seconds（默认 30s）未完成时自动转后台不杀进程并返回 process_id，随后用 workenv_process 读日志/发 stdin/停止；is_daemon=true 用于长期服务。" +
                    "禁止前台 sleep >= 25 秒空等；审批按会话权限档位执行。",
                bgToolSummary = "管理本会话通过 workenv_shell 启动的终端进程（list 列表 / read 实时读日志 / input 发送 stdin 或 Ctrl+C / stop 终止进程树）。" +
                    "运行中即可实时读取增量或尾部输出，无需等待进程结束。",
            )
        }

    companion object {
        fun android(abi: String = "arm64-v8a"): PlatformWorkEnvProfile = PlatformWorkEnvProfile(
            osName = "Android",
            abi = abi,
            defaultKind = WorkEnvKind.ANDROID_PROOT,
            supportsContainer = true,
            exposeSeparateNativeShell = false,
            nativeShellBinary = "/system/bin/sh",
        )

        // 按真实宿主 JVM 环境推导工作环境档案，取代纯 JVM 层写死 Android 默认值。
        fun forCurrentHost(
            abi: String = System.getProperty("os.arch").orEmpty().ifBlank { "unknown" },
            osName: String = System.getProperty("os.name").orEmpty(),
            javaVmName: String = System.getProperty("java.vm.name").orEmpty(),
        ): PlatformWorkEnvProfile {
            if (javaVmName.contains("Dalvik", ignoreCase = true) || osName.contains("Android", ignoreCase = true)) {
                return android(abi)
            }
            if (osName.startsWith("Windows", ignoreCase = true)) {
                return PlatformWorkEnvProfile(
                    osName = "Windows",
                    abi = abi,
                    defaultKind = WorkEnvKind.HOST_SANDBOX,
                    supportsContainer = true,
                    exposeSeparateNativeShell = false,
                    nativeShellBinary = "cmd.exe",
                )
            }
            val normalizedOs = osName.ifBlank { "Linux" }
            return PlatformWorkEnvProfile(
                osName = normalizedOs,
                abi = abi,
                defaultKind = WorkEnvKind.HOST_SANDBOX,
                supportsContainer = true,
                exposeSeparateNativeShell = false,
                nativeShellBinary = "/bin/sh",
            )
        }
    }
}

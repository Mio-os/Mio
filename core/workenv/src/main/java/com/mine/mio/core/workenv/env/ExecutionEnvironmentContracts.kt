package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.WorkEnvFileEntry
import com.mine.mio.core.model.WorkEnvFileText
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.model.text.TextEncoding
import com.mine.mio.core.model.text.WindowedTextSource
import com.mine.mio.core.workenv.linuxenv.ShellResult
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

// Shell 执行目标：auto 按平台与安装态自动选择；native 强制宿主机原生；container 强制容器环境
enum class ShellTarget(val wire: String) {
    AUTO("auto"),
    NATIVE("native"),
    CONTAINER("container");

    companion object {
        fun parse(raw: String?): ShellTarget? = when (raw?.trim()?.lowercase()) {
            null, "", "auto" -> AUTO
            "native" -> NATIVE
            "container" -> CONTAINER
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
)

interface ShellBackend {
    val id: String
    val shellDisplayName: String
    val supportsContainer: Boolean
    fun isAvailable(envId: String): Boolean
    suspend fun execute(request: ShellExecRequest): ShellResult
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
    fun defaultDescriptor(defaultCwd: String): EnvironmentDescriptor = when (defaultKind) {
        WorkEnvKind.ANDROID_PROOT -> EnvironmentDescriptor(
            osName = osName,
            shellName = "sh",
            kind = defaultKind,
            defaultCwd = defaultCwd,
            supportsContainer = true,
            exposeNativeShell = exposeSeparateNativeShell,
            rootHint = "已绑定工作区时 /workspace 指向私有目录、/ext 指向已挂载共享存储；未绑定工作区时默认操作内置原生目录；skills/ 前缀指向全局技能目录",
            shellToolSummary = "在工作环境中执行一条非交互 shell 命令。默认走当前平台原生环境（Android 原生 /system/bin/sh，无需绑定工作区或安装容器即可直接运行，但系统命令有限）；" +
                "如需完整 Linux 工具链（python/git/apk 等）或隔离环境，请显式指定 target=\"container\" 进入已绑定工作区的 proot 容器。" +
                "默认 cwd 为会话工作目录；stdout+stderr 合流回传，超 128KB 截断；调用审批按会话权限档位执行。",
            bgToolSummary = "在工作环境后台执行命令，立即返回 jobId。默认走当前平台原生环境，显式指定 target=\"container\" 可进入已绑定工作区的 proot 容器；" +
                "完成或失败后默认自动通知，静默会话不通知。需要进度时用 workenv_bg_status，结束后用 workenv_bg_output 读输出。" +
                "默认 1800 秒超时（上限 7200），到时限自动终止。",
        )
        WorkEnvKind.HOST_SANDBOX, WorkEnvKind.HOST_DIRECT -> {
            val shellLabel = if (osName.startsWith("Windows", ignoreCase = true)) "PowerShell/cmd" else "bash/sh"
            EnvironmentDescriptor(
                osName = osName,
                shellName = shellLabel,
                kind = defaultKind,
                defaultCwd = defaultCwd,
                supportsContainer = false,
                exposeNativeShell = false,
                rootHint = "默认操作当前工作区宿主机目录（未绑定工作区时使用内置默认目录；宿主机直通模式支持绝对路径），skills/ 前缀指向全局技能目录",
                shellToolSummary = "在当前 $osName 工作环境中执行一条非交互 $shellLabel 命令。" +
                    "默认走 $osName 原生环境（无需绑定工作区即可运行）；如需隔离容器，请显式指定 target=\"container\"（要求已绑定工作区并配置容器）。" +
                    "默认工作目录为当前会话目录（$defaultCwd），可经 cwd 参数指定目录；" +
                    "避免交互式/前台常驻命令；stdout+stderr 合流回传，超 128KB 截断；调用审批按会话权限档位执行。",
                bgToolSummary = "在当前 $osName 工作环境后台执行 $shellLabel 命令，立即返回 jobId。" +
                    "默认走宿主机原生环境，显式指定 target=\"container\" 可进入可选容器环境；" +
                    "完成或失败后默认自动通知，静默会话不通知；需要进度时用 workenv_bg_status，结束后用 workenv_bg_output 读输出。" +
                    "默认 1800 秒超时（上限 7200），到时限自动终止。",
            )
        }
    }
}

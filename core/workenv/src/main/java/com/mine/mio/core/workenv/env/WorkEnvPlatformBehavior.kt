package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.WorkEnvKind
import java.io.File

// 宿主机/工作区根策略解析输入上下文（平台无关值对象）
data class HostRootsContext(
    val defaultKind: WorkEnvKind,
    val hostAccessGranted: Boolean,
    val readableSharedRoot: File?,
    val rawSharedRoot: File?,
    val privateDefaultDir: File,
    val deniedReason: String,
    val privilegeGateway: HostPrivilegeGateway?,
    val requestedMetaKind: WorkEnvKind? = null,
)

// 平台解析后的宿主机/工作区根策略结果
data class HostRootsResolution(
    val kind: WorkEnvKind,
    val allowDirect: Boolean,
    val additionalAllowedRoots: List<File>,
    val externalDir: File?,
    val policyExternalDir: File?,
    val externalError: String?,
    val globalExtension: Boolean,
)

// 目录浏览器快捷根推导输入上下文
data class HostQuickRootsContext(
    val defaultPath: String,
    val allowDirect: Boolean,
    val hostAccessGranted: Boolean,
    val sharedStorageRoot: File?,
    val privateDefaultDir: File,
    val privilegeGateway: HostPrivilegeGateway?,
)

// 平台级工作环境行为策略槽：把 Android 特权根/存储提示与 Windows 盘符/.exe 探测从公共引擎剥离为声明式插槽。
// 默认实现为纯净 POSIX 语义（Linux / macOS），宿主插件按需覆写。
interface WorkEnvPlatformBehavior {

    fun resolveHostRoots(ctx: HostRootsContext): HostRootsResolution {
        val allowDirect = if (ctx.requestedMetaKind != null) {
            ctx.requestedMetaKind == WorkEnvKind.HOST_DIRECT || ctx.hostAccessGranted
        } else {
            ctx.defaultKind == WorkEnvKind.HOST_DIRECT && ctx.hostAccessGranted
        }
        val kind = if (allowDirect) WorkEnvKind.HOST_DIRECT else WorkEnvKind.HOST_SANDBOX
        val externalDir = if (ctx.requestedMetaKind != null) {
            if (allowDirect) ctx.readableSharedRoot else null
        } else {
            if (ctx.hostAccessGranted) ctx.readableSharedRoot else null
        }
        return HostRootsResolution(
            kind = kind,
            allowDirect = allowDirect,
            additionalAllowedRoots = emptyList(),
            externalDir = externalDir,
            policyExternalDir = null,
            externalError = null,
            globalExtension = allowDirect,
        )
    }

    fun hostQuickRoots(ctx: HostQuickRootsContext): List<HostDirectoryRoot> = emptyList()

    fun workspaceHostAccessGranted(hostStorageGranted: Boolean): Boolean = true

    fun storagePermissionHint(hostStorageGranted: Boolean, forWorkspace: Boolean): String? = null

    fun candidateBinaryNames(tool: String, pathExtEnv: String? = null): List<String> = listOf(tool)

    fun isExecutableBinary(file: File): Boolean = file.isFile && file.canExecute()

    val hasBackgroundDaemonReclaimWarning: Boolean get() = false

    val pollsStoragePermissionChanges: Boolean get() = false

    val usesContainerRootfsFileView: Boolean get() = false

    fun defaultDescriptor(profile: PlatformWorkEnvProfile, defaultCwd: String): EnvironmentDescriptor =
        buildDesktopDescriptor(profile = profile, defaultCwd = defaultCwd, shellLabel = "bash/sh", chainHint = "")
}

// 纯净 POSIX（Linux / macOS）宿主行为
object PosixWorkEnvBehavior : WorkEnvPlatformBehavior

// Windows 宿主行为：多盘符快捷根、PATHEXT/.exe 二进制探测与 PowerShell 5.1 串联提示
object WindowsWorkEnvBehavior : WorkEnvPlatformBehavior {

    private val defaultPathExts = listOf(".exe", ".cmd", ".bat")

    override fun hostQuickRoots(ctx: HostQuickRootsContext): List<HostDirectoryRoot> {
        if (!ctx.allowDirect) return emptyList()
        val seen = LinkedHashSet<String>()
        return buildList {
            File.listRoots().orEmpty()
                .filter { it.isDirectory && it.canRead() }
                .forEach { drive ->
                    val drivePath = HostDirectoryPathPolicy.normalizeDisplay(drive)
                    val key = drivePath.lowercase()
                    if (seen.add(key)) {
                        val label = drivePath.trimEnd('/')
                        add(HostDirectoryRoot(id = "drive_$label", label = label, path = drivePath))
                    }
                }
        }
    }

    override fun candidateBinaryNames(tool: String, pathExtEnv: String?): List<String> {
        val hasExt = '.' in tool.substringAfterLast('/').substringAfterLast('\\')
        if (hasExt) return listOf(tool)
        val rawExt = pathExtEnv ?: ".EXE;.CMD;.BAT;.COM"
        val exts = rawExt
            .split(';')
            .map { it.trim().lowercase() }
            .filter { it.startsWith(".") }
            .ifEmpty { defaultPathExts }
        return exts.map { "$tool$it" } + tool
    }

    override fun isExecutableBinary(file: File): Boolean = file.isFile

    override fun defaultDescriptor(profile: PlatformWorkEnvProfile, defaultCwd: String): EnvironmentDescriptor =
        buildDesktopDescriptor(
            profile = profile,
            defaultCwd = defaultCwd,
            shellLabel = "PowerShell/cmd",
            chainHint = "（Windows PowerShell 5.1 不支持 &&/|| 串联，多条命令请用 ; 分隔）",
        )
}

// Android 宿主行为：共享存储授权、ADB/Root 特权白名单与快捷根、后台保活提醒与 Android 原生 sh 描述
object AndroidWorkEnvBehavior : WorkEnvPlatformBehavior {

    override val hasBackgroundDaemonReclaimWarning: Boolean = true

    override fun workspaceHostAccessGranted(hostStorageGranted: Boolean): Boolean = hostStorageGranted

    override fun storagePermissionHint(hostStorageGranted: Boolean, forWorkspace: Boolean): String? = when {
        hostStorageGranted -> null
        forWorkspace -> "授予「所有文件访问」权限后可浏览手机存储目录"
        else -> "授予「所有文件访问」权限后可浏览并选择手机存储任意目录"
    }

    override fun resolveHostRoots(ctx: HostRootsContext): HostRootsResolution {
        val tier = ctx.privilegeGateway?.effectiveTier() ?: AndroidPrivilegeTier.STANDARD
        val grantedShared = if (ctx.hostAccessGranted) ctx.readableSharedRoot else null
        val allowDirect = (ctx.requestedMetaKind == WorkEnvKind.HOST_DIRECT) || tier == AndroidPrivilegeTier.ROOT
        val extraRoots = buildList {
            if (ctx.hostAccessGranted) {
                grantedShared?.let(::add)
                add(ctx.privateDefaultDir.canonicalFile)
            }
            if (tier.atLeast(AndroidPrivilegeTier.ADB)) {
                add(File("/data/local/tmp"))
                (grantedShared ?: ctx.rawSharedRoot)?.let { ext ->
                    add(File(ext, "Android/data"))
                    add(File(ext, "Android/obb"))
                }
            }
        }
        val effectiveKind = when {
            allowDirect -> WorkEnvKind.HOST_DIRECT
            grantedShared != null || tier.atLeast(AndroidPrivilegeTier.ADB) -> WorkEnvKind.HOST_DIRECT
            else -> WorkEnvKind.HOST_SANDBOX
        }
        val externalError = if (ctx.requestedMetaKind != null) {
            when {
                !ctx.hostAccessGranted -> ctx.deniedReason
                ctx.readableSharedRoot == null -> "共享存储不可用"
                else -> null
            }
        } else {
            null
        }
        return HostRootsResolution(
            kind = effectiveKind,
            allowDirect = allowDirect,
            additionalAllowedRoots = extraRoots,
            externalDir = grantedShared,
            policyExternalDir = if (ctx.requestedMetaKind != null) grantedShared else null,
            externalError = externalError,
            globalExtension = if (ctx.requestedMetaKind != null) ctx.hostAccessGranted else (allowDirect || ctx.hostAccessGranted),
        )
    }

    override fun hostQuickRoots(ctx: HostQuickRootsContext): List<HostDirectoryRoot> = buildList {
        val shared = ctx.sharedStorageRoot
        val tier = ctx.privilegeGateway?.effectiveTier() ?: AndroidPrivilegeTier.STANDARD
        if (shared != null) {
            val sharedPath = HostDirectoryPathPolicy.normalizeDisplay(shared)
            if (sharedPath != ctx.defaultPath) {
                add(
                    HostDirectoryRoot(
                        id = "android_storage",
                        label = "手机存储",
                        path = sharedPath,
                        accessible = ctx.hostAccessGranted,
                    ),
                )
            }
        }
        val privateDir = HostDirectoryPathPolicy.normalizeDisplay(ctx.privateDefaultDir.canonicalFile)
        if (privateDir != ctx.defaultPath) {
            add(HostDirectoryRoot(id = "android_private", label = "应用私有目录", path = privateDir))
        }
        if (tier.atLeast(AndroidPrivilegeTier.ADB)) {
            if (shared != null) {
                val androidData = HostDirectoryPathPolicy.normalizeDisplay(File(shared, "Android/data"))
                if (none { it.path == androidData }) {
                    add(HostDirectoryRoot(id = "android_data", label = "Android/data", path = androidData))
                }
            }
            if (none { it.path == "/data/local/tmp" }) {
                add(HostDirectoryRoot(id = "android_tmp", label = "/data/local/tmp", path = "/data/local/tmp"))
            }
        }
        if (tier == AndroidPrivilegeTier.ROOT) {
            listOf(
                Triple("android_root", "系统根 (/)", "/"),
                Triple("android_data_data", "/data/data", "/data/data"),
                Triple("android_adb", "/data/adb", "/data/adb"),
            ).forEach { (id, label, path) ->
                if (none { it.path == path }) {
                    add(HostDirectoryRoot(id = id, label = label, path = path))
                }
            }
        }
    }

    override val pollsStoragePermissionChanges: Boolean get() = true

    override val usesContainerRootfsFileView: Boolean get() = true

    override fun defaultDescriptor(profile: PlatformWorkEnvProfile, defaultCwd: String): EnvironmentDescriptor =
        EnvironmentDescriptor(
            osName = profile.osName,
            shellName = "sh",
            kind = profile.defaultKind,
            defaultCwd = defaultCwd,
            supportsContainer = profile.supportsContainer,
            exposeNativeShell = profile.exposeSeparateNativeShell,
            rootHint = "当前工作目录为 $defaultCwd；已授「所有文件访问」权限时可直接访问手机共享存储，skills/ 前缀指向全局技能目录",
            shellToolSummary = "在工作环境中执行 shell 命令（支持同步、后台与常驻模式）。" +
                "读写/搜索/修改文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch，不要用 shell 跑 cat/grep/sed。" +
                "默认走 Android 原生 /system/bin/sh；如需完整 Linux 工具链（git/python/apk 等）或隔离环境，请指定 target=\"container\" 进入 proot 容器。" +
                "前台等待 wait_seconds（默认 30s）未完成时自动转后台不杀进程并返回 process_id，随后用 workenv_process 读日志/发 stdin/停止。" +
                "禁止前台 sleep >= 25 秒空等；审批按会话权限档位执行。",
            bgToolSummary = "专管本会话通过 workenv_shell 启动的终端进程（list 列表 / read 实时读日志 / input 发送 stdin 或 Ctrl+C / stop 终止进程树）。" +
                "需要看终端实时输出或向运行中命令输入内容时优先用本工具；查看 MCP/生图/生视频等跨类型后台总账请用 job_list/job_output。",
        )
}

private fun buildDesktopDescriptor(
    profile: PlatformWorkEnvProfile,
    defaultCwd: String,
    shellLabel: String,
    chainHint: String,
): EnvironmentDescriptor = EnvironmentDescriptor(
    osName = profile.osName,
    shellName = shellLabel,
    kind = profile.defaultKind,
    defaultCwd = defaultCwd,
    supportsContainer = profile.supportsContainer,
    exposeNativeShell = false,
    rootHint = "默认操作当前工作区宿主机目录（未绑定工作区时使用内置默认目录；宿主机直通模式支持绝对路径），skills/ 前缀指向全局技能目录",
    shellToolSummary = "在当前 ${profile.osName} 工作环境中执行 $shellLabel 命令$chainHint（支持同步、后台与常驻模式）。" +
        "读写/搜索/修改文件优先用 workenv_read_file/grep/glob/edit_file/apply_patch，不要用 shell 跑 cat/grep/sed。" +
        "默认走 ${profile.osName} 原生环境；运行不信任脚本或需要 OS 沙箱隔离（bwrap/sandbox-exec/Windows 沙箱）时，请指定 target=\"container\"。" +
        "前台等待 wait_seconds（默认 30s）未完成时自动转后台不杀进程并返回 process_id，随后用 workenv_process 读日志/发 stdin/停止；is_daemon=true 用于长期服务。" +
        "禁止前台 sleep >= 25 秒空等；审批按会话权限档位执行。",
    bgToolSummary = "管理本会话通过 workenv_shell 启动的终端进程（list 列表 / read 实时读日志 / input 发送 stdin 或 Ctrl+C / stop 终止进程树）。" +
        "运行中即可实时读取增量或尾部输出，无需等待进程结束。",
)

package com.mine.mio.core.workenv.env

import com.mine.mio.core.model.AndroidPrivilegeTier
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.WorkEnvKind
import com.mine.mio.core.workenv.WorkEnvEngine
import java.io.File

// 宿主机/工作区目录浏览器（纯 JVM，Android / Linux / Windows 三端同构）：
// 为可视化目录选择面板提供快捷根清单、子目录列表与就地建目录能力。
internal object HostDirectoryBrowser {

    private const val MAX_DIR_ENTRIES = 300
    private val PROJECT_INSTRUCTION_FILES = listOf("AGENTS.md", "CLAUDE.md", "GEMINI.md")

    fun browseRoots(engine: WorkEnvEngine, workenvId: String): HostDirectoryRoots {
        val osName = engine.platformProfile.osName
        val isAndroid = osName.equals("Android", ignoreCase = true)
        val isWindows = osName.startsWith("Windows", ignoreCase = true)

        if (workenvId.isNotBlank()) {
            val roots = engine.roots(workenvId)
                ?: return HostDirectoryRoots(osName = osName, hostAccessGranted = true)
            val list = mutableListOf<HostDirectoryRoot>()
            val defaultPath = roots.paths.defaultCwd
            list += HostDirectoryRoot(
                id = "workspace_default",
                label = "工作区根目录",
                path = defaultPath,
                isDefault = true,
                isWorkspace = true,
            )
            if (roots.kind == WorkEnvKind.ANDROID_PROOT && roots.external != null) {
                list += HostDirectoryRoot(
                    id = "container_ext",
                    label = "共享存储 (/ext)",
                    path = "/ext",
                )
            } else if (roots.kind == WorkEnvKind.HOST_DIRECT) {
                appendHostQuickRoots(list, engine, isAndroid, isWindows, defaultPath, allowDirect = true)
            }
            return HostDirectoryRoots(
                osName = osName,
                defaultPath = defaultPath,
                roots = list.distinctBy { it.path },
                hostAccessGranted = roots.external != null || !isAndroid,
                permissionHint = if (isAndroid && roots.external == null) "授予全文件访问权限后可浏览手机存储目录" else null,
            )
        }

        val native = engine.defaultNativeRoots()
        val defaultPath = native.paths.defaultCwd
        val hostGranted = engine.isHostStorageGranted()
        val list = mutableListOf<HostDirectoryRoot>()
        list += HostDirectoryRoot(
            id = "default",
            label = "默认工作目录",
            path = defaultPath,
            isDefault = true,
        )
        appendHostQuickRoots(list, engine, isAndroid, isWindows, defaultPath, allowDirect = native.kind == WorkEnvKind.HOST_DIRECT)

        // 将已创建的宿主机工作区作为快捷入口一并展示，方便直接点选
        engine.store.listAll().forEach { env ->
            val targetDir = engine.roots(env.id)?.workspace ?: return@forEach
            val display = HostDirectoryPathPolicy.normalizeDisplay(targetDir.canonicalFile)
            if (native.paths.directory(display) != null && list.none { it.path == display }) {
                list += HostDirectoryRoot(
                    id = "workenv_${env.id}",
                    label = env.name,
                    path = display,
                    isWorkspace = true,
                )
            }
        }

        return HostDirectoryRoots(
            osName = osName,
            defaultPath = defaultPath,
            roots = list.distinctBy { it.id to it.path },
            hostAccessGranted = hostGranted,
            permissionHint = if (isAndroid && !hostGranted) "授予全文件访问权限后可浏览并选择手机存储任意目录" else null,
        )
    }

    fun listDirectories(engine: WorkEnvEngine, workenvId: String, path: String): HostDirectoryListing {
        val roots = if (workenvId.isBlank()) engine.defaultNativeRoots() else engine.roots(workenvId)
            ?: return HostDirectoryListing(currentPath = path, error = "绑定的工作区不存在")
        val targetPath = path.trim().ifBlank { roots.paths.defaultCwd }
        val resolved = roots.paths.directory(targetPath)
            ?: return HostDirectoryListing(
                currentPath = targetPath,
                canCreate = false,
                error = "目录不存在或无访问权限",
            )
        val (displayPath, dir) = resolved
        val parentDisplay = resolveParentDisplay(roots, displayPath, dir)
        val bridge = engine.privilegedFileBridge
        if ((!dir.isDirectory || !dir.canRead()) && bridge?.isActive() == true) {
            val st = bridge.stat(displayPath)
            val entries = runCatching {
                bridge.listDir(displayPath, MAX_DIR_ENTRIES)
                    .asSequence()
                    .filter { it.isDirectory }
                    .sortedWith(compareBy<com.mine.mio.core.model.WorkEnvFileEntry>({ it.name.startsWith(".") }, { it.name.lowercase() }))
                    .take(MAX_DIR_ENTRIES)
                    .map { child ->
                        val childPath = if (displayPath == "/") "/${child.name}" else "${displayPath.trimEnd('/')}/${child.name}"
                        HostDirectoryEntry(
                            name = child.name,
                            path = childPath,
                            hasProjectInstructions = false,
                            writable = st.writable,
                        )
                    }
                    .toList()
            }.getOrElse {
                return HostDirectoryListing(
                    currentPath = displayPath,
                    parentPath = parentDisplay,
                    canCreate = st.writable,
                    error = "特权读取目录失败：${it.message ?: it.javaClass.simpleName}",
                )
            }
            return HostDirectoryListing(
                currentPath = displayPath,
                parentPath = parentDisplay,
                entries = entries,
                canCreate = st.writable,
            )
        }
        val children = runCatching {
            dir.listFiles()?.asSequence()
                ?.filter { it.isDirectory && it.canRead() }
                ?.sortedWith(compareBy<File>({ it.name.startsWith(".") }, { it.name.lowercase() }))
                ?.take(MAX_DIR_ENTRIES)
                ?.mapNotNull { child ->
                    val childDisplay = childDisplayPath(roots, displayPath, child) ?: return@mapNotNull null
                    HostDirectoryEntry(
                        name = child.name,
                        path = childDisplay,
                        hasProjectInstructions = PROJECT_INSTRUCTION_FILES.any { File(child, it).isFile },
                        writable = child.canWrite(),
                    )
                }
                ?.toList()
                .orEmpty()
        }.getOrElse {
            return HostDirectoryListing(
                currentPath = displayPath,
                parentPath = parentDisplay,
                canCreate = dir.canWrite(),
                error = "读取目录失败：${it.message ?: it.javaClass.simpleName}",
            )
        }
        return HostDirectoryListing(
            currentPath = displayPath,
            parentPath = parentDisplay,
            entries = children,
            canCreate = dir.canWrite(),
        )
    }

    fun createDirectory(engine: WorkEnvEngine, workenvId: String, parentPath: String, name: String): String? {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty() || trimmedName == "." || trimmedName == ".." ||
            '/' in trimmedName || '\\' in trimmedName || '\u0000' in trimmedName
        ) return null
        val roots = if (workenvId.isBlank()) engine.defaultNativeRoots() else engine.roots(workenvId) ?: return null
        val targetParent = parentPath.trim().ifBlank { roots.paths.defaultCwd }
        val (parentDisplay, parentDir) = roots.paths.directory(targetParent) ?: return null
        val newDir = File(parentDir, trimmedName)
        if (parentDir.isDirectory && parentDir.canWrite()) {
            if (!newDir.exists() && !newDir.mkdir()) return null
            if (!newDir.isDirectory) return null
            val display = childDisplayPath(roots, parentDisplay, newDir) ?: return null
            return roots.paths.directory(display)?.first
        }
        val bridge = engine.privilegedFileBridge?.takeIf { it.isActive() } ?: return null
        val targetPath = if (parentDisplay == "/") "/$trimmedName" else "${parentDisplay.trimEnd('/')}/$trimmedName"
        if (!bridge.mkdir(targetPath)) return null
        return roots.paths.directory(targetPath)?.first
    }

    private fun appendHostQuickRoots(
        list: MutableList<HostDirectoryRoot>,
        engine: WorkEnvEngine,
        isAndroid: Boolean,
        isWindows: Boolean,
        defaultPath: String,
        allowDirect: Boolean,
    ) {
        if (isAndroid) {
            val shared = engine.defaultSharedStorageRoot()
            val granted = engine.isHostStorageGranted()
            val tier = engine.privilegeGateway?.effectiveTier() ?: AndroidPrivilegeTier.STANDARD
            if (shared != null) {
                val sharedPath = HostDirectoryPathPolicy.normalizeDisplay(shared)
                if (sharedPath != defaultPath) {
                    list += HostDirectoryRoot(
                        id = "android_storage",
                        label = "手机存储",
                        path = sharedPath,
                        accessible = granted,
                    )
                }
            }
            val privateDir = HostDirectoryPathPolicy.normalizeDisplay(engine.privateDefaultDir.canonicalFile)
            if (privateDir != defaultPath) {
                list += HostDirectoryRoot(
                    id = "android_private",
                    label = "应用私有目录",
                    path = privateDir,
                )
            }
            if (tier.atLeast(AndroidPrivilegeTier.ADB)) {
                if (shared != null) {
                    val androidData = HostDirectoryPathPolicy.normalizeDisplay(File(shared, "Android/data"))
                    if (list.none { it.path == androidData }) {
                        list += HostDirectoryRoot(
                            id = "android_data",
                            label = "Android/data",
                            path = androidData,
                        )
                    }
                }
                if (list.none { it.path == "/data/local/tmp" }) {
                    list += HostDirectoryRoot(
                        id = "android_tmp",
                        label = "/data/local/tmp",
                        path = "/data/local/tmp",
                    )
                }
            }
            if (tier == AndroidPrivilegeTier.ROOT) {
                listOf(
                    Triple("android_root", "系统根 (/)", "/"),
                    Triple("android_data_data", "/data/data", "/data/data"),
                    Triple("android_adb", "/data/adb", "/data/adb"),
                ).forEach { (id, label, path) ->
                    if (list.none { it.path == path }) {
                        list += HostDirectoryRoot(id = id, label = label, path = path)
                    }
                }
            }
            return
        }
        if (!allowDirect) return
        // Linux / macOS 共用同一棵根目录树，面包屑路径栏已支持从 `/` 起逐级直达，不再平铺多余的「主目录」「根目录」标签；
        // 仅 Windows 多盘符属于互相独立的目录树，提供盘符快速切换。
        if (isWindows) {
            File.listRoots().orEmpty()
                .filter { it.isDirectory && it.canRead() }
                .forEach { drive ->
                    val drivePath = HostDirectoryPathPolicy.normalizeDisplay(drive)
                    val label = drivePath.trimEnd('/')
                    if (list.none { it.path.equals(drivePath, ignoreCase = true) }) {
                        list += HostDirectoryRoot(
                            id = "drive_$label",
                            label = label,
                            path = drivePath,
                        )
                    }
                }
        }
    }

    private fun resolveParentDisplay(roots: WorkEnvEngine.Roots, displayPath: String, dir: File): String? {
        if (roots.kind == WorkEnvKind.ANDROID_PROOT) {
            val trimmed = displayPath.trimEnd('/')
            val slash = trimmed.lastIndexOf('/')
            if (slash <= 0) return null
            val candidate = trimmed.substring(0, slash)
            return roots.paths.directory(candidate)?.first?.takeIf { it != displayPath }
        }
        val parent = dir.parentFile ?: return null
        val candidate = HostDirectoryPathPolicy.normalizeDisplay(parent.canonicalFile)
        return roots.paths.directory(candidate)?.first?.takeIf { it != displayPath }
    }

    private fun childDisplayPath(roots: WorkEnvEngine.Roots, parentDisplay: String, child: File): String? =
        if (roots.kind == WorkEnvKind.ANDROID_PROOT) {
            "${parentDisplay.trimEnd('/')}/${child.name}"
        } else {
            runCatching { HostDirectoryPathPolicy.normalizeDisplay(child.canonicalFile) }.getOrNull()
        }
}

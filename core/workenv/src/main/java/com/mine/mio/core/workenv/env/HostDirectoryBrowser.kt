package com.mine.mio.core.workenv.env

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
        if (!newDir.exists() && !newDir.mkdir()) return null
        if (!newDir.isDirectory) return null
        val display = childDisplayPath(roots, parentDisplay, newDir) ?: return null
        return roots.paths.directory(display)?.first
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
            return
        }
        if (!allowDirect) return
        val home = System.getProperty("user.home")?.takeIf { it.isNotBlank() }
            ?.let { runCatching { File(it).canonicalFile }.getOrNull() }
            ?.takeIf { it.isDirectory && it.canRead() }
        if (home != null) {
            val homePath = HostDirectoryPathPolicy.normalizeDisplay(home)
            if (homePath != defaultPath) {
                list += HostDirectoryRoot(
                    id = "host_home",
                    label = if (isWindows) "用户目录" else "主目录",
                    path = homePath,
                )
            }
        }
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
        } else {
            val fsRoot = File("/")
            if (fsRoot.isDirectory && fsRoot.canRead() && list.none { it.path == "/" }) {
                list += HostDirectoryRoot(
                    id = "host_root",
                    label = "根目录 (/)",
                    path = "/",
                )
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

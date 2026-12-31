package com.mine.mio.core.container.env

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.container.env.ContainerAccessMode
import com.mine.mio.core.container.ContainerEngine
import java.io.File

// 宿主机/工作区目录浏览器（纯 JVM，平台差异全部由 PlatformContainerProfile 声明式行为槽提供）：
// 为可视化目录选择面板提供快捷根清单、子目录列表与就地建目录能力。
internal object HostDirectoryBrowser {

    private const val MAX_DIR_ENTRIES = 500
    private val PROJECT_INSTRUCTION_FILES = listOf("AGENTS.md", "CLAUDE.md", "GEMINI.md")

    fun browseRoots(engine: ContainerEngine, workspaceId: String): HostDirectoryRoots {
        val profile = engine.platformProfile
        val osName = profile.osName

        if (workspaceId.isNotBlank()) {
            val roots = engine.workspaceRoots(workspaceId) ?: engine.roots(workspaceId)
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
            if (roots.kind == ContainerAccessMode.HOST_DIRECT) {
                appendHostQuickRoots(list, engine, defaultPath, allowDirect = true)
            }
            val storageGranted = engine.isHostStorageGranted()
            val hostGranted = profile.workspaceHostAccessGranted(storageGranted)
            return HostDirectoryRoots(
                osName = osName,
                defaultPath = defaultPath,
                roots = list.distinctBy { it.path },
                hostAccessGranted = hostGranted,
                permissionHint = profile.storagePermissionHint(storageGranted, forWorkspace = true),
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
        appendHostQuickRoots(list, engine, defaultPath, allowDirect = native.kind == ContainerAccessMode.HOST_DIRECT)

        // 将已创建的工作区作为快捷入口一并展示，方便直接点选
        engine.workspaceStore.listAll().forEach { ws ->
            if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(ws.path) || LocalPathSecurity.hasNtfsAdsColon(ws.path)) {
                return@forEach
            }
            val targetDir = File(ws.path).takeIf { it.isDirectory } ?: return@forEach
            val display = HostDirectoryPathPolicy.normalizeDisplay(targetDir.canonicalFile)
            if (list.none { it.path == display }) {
                list += HostDirectoryRoot(
                    id = "workspace_${ws.id}",
                    label = ws.name,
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
            permissionHint = profile.storagePermissionHint(hostGranted, forWorkspace = false),
        )
    }

    fun listDirectories(
        engine: ContainerEngine,
        workspaceId: String,
        path: String,
        includeFiles: Boolean = false,
    ): HostDirectoryListing {
        val roots = if (workspaceId.isBlank()) {
            engine.defaultNativeRoots()
        } else {
            engine.workspaceRoots(workspaceId) ?: engine.roots(workspaceId) ?: engine.defaultNativeRoots()
        }
        val targetPath = path.trim().ifBlank { roots.paths.defaultCwd }
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(targetPath) || LocalPathSecurity.hasNtfsAdsColon(targetPath)) {
            return HostDirectoryListing(
                currentPath = targetPath,
                canCreate = false,
                error = "禁止访问网络共享、设备路径或非法路径",
            )
        }
        // 用户主动浏览本机/节点文件树时，只要操作系统允许读取就全部放行，不人为截拦。
        val directCandidate = runCatching { File(targetPath).toPath().toRealPath().toFile() }.getOrNull()
        val resolved = when {
            directCandidate != null && directCandidate.isDirectory && directCandidate.canRead() ->
                HostDirectoryPathPolicy.normalizeDisplay(directCandidate) to directCandidate
            else -> roots.paths.directory(targetPath)
        } ?: return HostDirectoryListing(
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
                    .filter { includeFiles || it.isDirectory }
                    .sortedWith(
                        compareBy<com.mine.mio.core.model.ContainerFileEntry>(
                            { !it.isDirectory },
                            { it.name.startsWith(".") },
                            { it.name.lowercase() },
                        ),
                    )
                    .take(MAX_DIR_ENTRIES)
                    .map { child ->
                        val childPath = if (displayPath == "/") "/${child.name}" else "${displayPath.trimEnd('/')}/${child.name}"
                        HostDirectoryEntry(
                            name = child.name,
                            path = childPath,
                            isDirectory = child.isDirectory,
                            sizeBytes = child.sizeBytes,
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
                ?.filter { child ->
                    child.canRead() && (child.isDirectory || (includeFiles && child.isFile))
                }
                ?.sortedWith(
                    compareBy<File>(
                        { !it.isDirectory },
                        { it.name.startsWith(".") },
                        { it.name.lowercase() },
                    ),
                )
                ?.take(MAX_DIR_ENTRIES)
                ?.mapNotNull { child ->
                    val childDisplay = childDisplayPath(child) ?: return@mapNotNull null
                    val isDir = child.isDirectory
                    HostDirectoryEntry(
                        name = child.name,
                        path = childDisplay,
                        isDirectory = isDir,
                        sizeBytes = if (isDir) 0L else child.length(),
                        hasProjectInstructions = isDir && PROJECT_INSTRUCTION_FILES.any { File(child, it).isFile },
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

    fun createDirectory(engine: ContainerEngine, workspaceId: String, parentPath: String, name: String): String? {
        if (!LocalPathSecurity.isValidDirectoryEntryName(name)) return null
        val trimmedName = name.trim()
        val roots = if (workspaceId.isBlank()) {
            engine.defaultNativeRoots()
        } else {
            engine.workspaceRoots(workspaceId) ?: engine.roots(workspaceId) ?: engine.defaultNativeRoots()
        }
        val targetParent = parentPath.trim().ifBlank { roots.paths.defaultCwd }
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(targetParent) || LocalPathSecurity.hasNtfsAdsColon(targetParent)) {
            return null
        }
        val directParent = runCatching { File(targetParent).toPath().toRealPath().toFile() }.getOrNull()
        val resolved = when {
            directParent != null && directParent.isDirectory ->
                HostDirectoryPathPolicy.normalizeDisplay(directParent) to directParent
            else -> roots.paths.directory(targetParent)
        } ?: return null
        val (parentDisplay, parentDir) = resolved
        val newDir = File(parentDir, trimmedName)
        if (parentDir.isDirectory && parentDir.canWrite()) {
            if (!newDir.exists() && !newDir.mkdir()) return null
            if (!newDir.isDirectory) return null
            return childDisplayPath(newDir)
        }
        val bridge = engine.privilegedFileBridge?.takeIf { it.isActive() } ?: return null
        val targetPath = if (parentDisplay == "/") "/$trimmedName" else "${parentDisplay.trimEnd('/')}/$trimmedName"
        if (!bridge.mkdir(targetPath)) return null
        return targetPath
    }

    private fun appendHostQuickRoots(
        list: MutableList<HostDirectoryRoot>,
        engine: ContainerEngine,
        defaultPath: String,
        allowDirect: Boolean,
    ) {
        val quickRoots = engine.platformProfile.hostQuickRoots(
            HostQuickRootsContext(
                defaultPath = defaultPath,
                allowDirect = allowDirect,
                hostAccessGranted = engine.isHostStorageGranted(),
                sharedStorageRoot = engine.defaultSharedStorageRoot(),
                privateDefaultDir = engine.privateDefaultDir,
                privilegeGateway = engine.privilegeGateway,
            ),
        )
        quickRoots.forEach { candidate ->
            if (list.none { it.path.equals(candidate.path, ignoreCase = true) }) {
                list += candidate
            }
        }
    }

    private fun resolveParentDisplay(roots: ContainerEngine.Roots, displayPath: String, dir: File): String? {
        val parent = dir.parentFile ?: return null
        val canon = runCatching { parent.canonicalFile }.getOrNull() ?: return null
        val candidate = HostDirectoryPathPolicy.normalizeDisplay(canon)
        if (candidate == displayPath) return null
        if (canon.isDirectory && canon.canRead()) return candidate
        return roots.paths.directory(candidate)?.first?.takeIf { it != displayPath }
    }

    private fun childDisplayPath(child: File): String? =
        runCatching { HostDirectoryPathPolicy.normalizeDisplay(child.canonicalFile) }.getOrNull()
}

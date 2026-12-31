package com.mine.mio.core.container.env

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.model.DEFAULT_WORKSPACE_CWD
import com.mine.mio.core.model.ContainerFileEntry
import com.mine.mio.core.container.filecore.PathGuard
import com.mine.mio.core.container.filecore.ContainerFileException
import java.io.File

// 宿主机目录路径策略（Linux / Windows / Android 受控 Linux）：支持相对路径、Linux 绝对路径与 Windows 盘符路径；
// allowHostDirect=false（HOST_SANDBOX）由 PathGuard 锁死在 rootDir 与 additionalAllowedRoots 内；
// allowHostDirect=true（HOST_DIRECT）允许宿主机任意可达绝对路径直通。
class HostDirectoryPathPolicy(
    rootDir: File,
    private val skillsDir: File? = null,
    private val allowHostDirect: Boolean = false,
    additionalAllowedRoots: List<File> = emptyList(),
    private val privilegedBridge: PrivilegedFileBridge? = null,
    externalDir: File? = null,
    private val externalError: String? = null,
) : EnvironmentPathPolicy {

    private val rootCanon: File = PrivilegedFileOps.safeCanonical(rootDir)
    private val externalCanon: File? = externalDir?.let { PrivilegedFileOps.safeCanonical(it) }
    private val extraRootsCanon: List<File> = (additionalAllowedRoots + listOfNotNull(externalCanon))
        .mapNotNull { runCatching { PrivilegedFileOps.safeCanonical(it) }.getOrNull() }
        .filter { it != rootCanon }
        .distinct()
    private val skillsCanon: File? = skillsDir?.let { PrivilegedFileOps.safeCanonical(it) }

    private fun isInsideAnyAllowedRoot(candidate: File): Boolean =
        PathGuard.isInside(rootCanon, candidate) || extraRootsCanon.any { PathGuard.isInside(it, candidate) }

    override val defaultCwd: String = normalizeDisplay(rootCanon)

    override fun isExplicit(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed) || LocalPathSecurity.hasNtfsAdsColon(trimmed)) {
            return false
        }
        val slash = trimmed.replace('\\', '/')
        return isAbsoluteHostPath(trimmed) ||
            slash == WORKSPACE_MOUNT || slash.startsWith("$WORKSPACE_MOUNT/") ||
            slash == "/$WORKSPACE_MOUNT" || slash.startsWith("/$WORKSPACE_MOUNT/") ||
            ((externalCanon != null || externalError != null) &&
                (slash == EXT_MOUNT || slash.startsWith("$EXT_MOUNT/") ||
                    slash == "/$EXT_MOUNT" || slash.startsWith("/$EXT_MOUNT/"))) ||
            slash == SKILLS_MOUNT || slash.startsWith("$SKILLS_MOUNT/") ||
            slash == "/$SKILLS_MOUNT" || slash.startsWith("/$SKILLS_MOUNT/")
    }

    override fun resolve(cwd: String, raw: String): ResolvedPath {
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(raw) || LocalPathSecurity.hasNtfsAdsColon(raw)) {
            throw ContainerFileException("路径非法或越界: $raw")
        }
        val trimmed = raw.trim()
        val slash = trimmed.replace('\\', '/')

        // 显式全局技能根（skills/... 或 /skills/...）
        extractMountTail(slash, SKILLS_MOUNT)?.let { rel ->
            val skills = skillsCanon ?: throw ContainerFileException("技能目录不可用")
            val target = if (rel.isEmpty()) skills else PathGuard.resolve(skills, rel)
                ?: throw ContainerFileException("路径非法或越界: $raw")
            return ResolvedPath(
                root = skills,
                rel = if (target == skills) "" else PathGuard.relativeTo(skills, target),
                prefix = "/$SKILLS_MOUNT/",
                skills = true,
            )
        }

        // 兼容提示词/技能沿用的 /workspace 或 workspace/ 写法：映射到本宿主机工作区根
        extractMountTail(slash, WORKSPACE_MOUNT)?.let { rel ->
            val target = if (rel.isEmpty()) rootCanon else PathGuard.resolve(rootCanon, rel)
                ?: throw ContainerFileException("路径非法或越界: $raw")
            return ResolvedPath(
                root = rootCanon,
                rel = if (target == rootCanon) "" else PathGuard.relativeTo(rootCanon, target),
                prefix = "",
            )
        }

        // 兼容历史会话/提示词沿用的 /ext 或 ext/ 写法：映射到已授权的共享存储根
        if (externalCanon != null || externalError != null) {
            extractMountTail(slash, EXT_MOUNT)?.let { rel ->
                val ext = externalCanon ?: throw ContainerFileException(externalError ?: "共享存储未挂载")
                val target = if (rel.isEmpty()) ext else PathGuard.resolve(ext, rel)
                    ?: throw ContainerFileException("路径非法或越界: $raw")
                return ResolvedPath(
                    root = ext,
                    rel = if (target == ext) "" else PathGuard.relativeTo(ext, target),
                    prefix = normalizeDisplay(ext).trimEnd('/') + "/",
                )
            }
        }

        val baseDir = resolveCwdFile(cwd) ?: rootCanon
        val candidate = PrivilegedFileOps.safeCanonical(
            when {
                trimmed.isEmpty() || trimmed == "." -> baseDir
                isAbsoluteHostPath(trimmed) -> File(trimmed)
                else -> File(baseDir, trimmed)
            },
        )

        if (PathGuard.isInside(rootCanon, candidate)) {
            return ResolvedPath(
                root = rootCanon,
                rel = if (candidate == rootCanon) "" else PathGuard.relativeTo(rootCanon, candidate),
                prefix = "",
            )
        }
        val matchedExtra = extraRootsCanon.firstOrNull { PathGuard.isInside(it, candidate) }
        if (matchedExtra != null) {
            return ResolvedPath(
                root = matchedExtra,
                rel = if (candidate == matchedExtra) "" else PathGuard.relativeTo(matchedExtra, candidate),
                prefix = normalizeDisplay(matchedExtra).trimEnd('/') + "/",
            )
        }
        if (!allowHostDirect) {
            throw ContainerFileException("路径非法或越界: $raw")
        }
        val parent = candidate.parentFile
        return if (parent == null) {
            ResolvedPath(
                root = candidate,
                rel = "",
                prefix = normalizeDisplay(candidate).trimEnd('/') + "/",
            )
        } else {
            val parentCanon = PrivilegedFileOps.safeCanonical(parent)
            ResolvedPath(
                root = parentCanon,
                rel = candidate.name,
                prefix = normalizeDisplay(parentCanon).trimEnd('/') + "/",
            )
        }
    }

    override fun directory(raw: String): Pair<String, File>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == DEFAULT_WORKSPACE_CWD || trimmed == WORKSPACE_MOUNT) {
            return if (isReadableDirectory(rootCanon)) defaultCwd to rootCanon else null
        }
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed) || LocalPathSecurity.hasNtfsAdsColon(trimmed)) {
            return null
        }
        val file = runCatching {
            val resolved = resolve(defaultCwd, trimmed)
            target(resolved)
        }.getOrNull() ?: return null
        if (!isReadableDirectory(file)) return null
        val canon = PrivilegedFileOps.safeCanonical(file)
        val display = normalizeDisplay(canon)
        return display to canon
    }

    override fun target(path: ResolvedPath): File? =
        if (path.rel.isEmpty()) PrivilegedFileOps.safeCanonical(path.root) else PathGuard.resolve(path.root, path.rel)

    override fun prefix(entry: ContainerFileEntry, resolved: ResolvedPath): ContainerFileEntry =
        entry.copy(relPath = resolved.prefix + entry.relPath)

    override fun resolveShellCwd(cwd: String, cwdFile: File?, raw: String?): Pair<String, File?> {
        val targetPath = raw?.trim().orEmpty()
        if (targetPath.isEmpty()) {
            val dir = cwdFile ?: resolveCwdFile(cwd) ?: throw ContainerFileException("工作目录已失效，请检查工作区路径。")
            return normalizeDisplay(dir) to dir
        }
        val resolved = resolve(cwd, targetPath)
        val dir = target(resolved)?.takeIf { isReadableDirectory(it) }
            ?: throw ContainerFileException("工作目录不存在或不可读: $targetPath")
        val canon = PrivilegedFileOps.safeCanonical(dir)
        return normalizeDisplay(canon) to canon
    }

    private fun resolveCwdFile(cwd: String): File? {
        val trimmed = cwd.trim()
        if (trimmed.isEmpty() || trimmed == DEFAULT_WORKSPACE_CWD || trimmed == WORKSPACE_MOUNT) {
            return rootCanon.takeIf { isReadableDirectory(it) }
        }
        if (LocalPathSecurity.hasUnsafeUncOrDevicePrefix(trimmed) || LocalPathSecurity.hasNtfsAdsColon(trimmed)) {
            return null
        }
        val candidate = if (isAbsoluteHostPath(trimmed)) File(trimmed) else File(rootCanon, trimmed)
        val canon = runCatching { PrivilegedFileOps.safeCanonical(candidate) }.getOrNull() ?: return null
        if (!allowHostDirect && !isInsideAnyAllowedRoot(canon)) return null
        return canon.takeIf { isReadableDirectory(it) }
    }

    private fun isReadableDirectory(file: File): Boolean {
        if (file.isDirectory && file.canRead()) return true
        val bridge = privilegedBridge ?: return false
        if (!bridge.isActive()) return false
        val st = bridge.stat(file.path)
        return st.exists && st.isDirectory && st.readable
    }

    companion object {
        private const val WORKSPACE_MOUNT = "workspace"
        private const val EXT_MOUNT = "ext"
        private const val SKILLS_MOUNT = "skills"

        fun isWindowsDrivePath(raw: String): Boolean = LocalPathSecurity.isWindowsDrivePath(raw)

        fun isUncPath(raw: String): Boolean = LocalPathSecurity.hasUncOrDevicePrefix(raw)

        fun isAbsoluteHostPath(raw: String): Boolean {
            val s = raw.trim()
            if (LocalPathSecurity.hasUncOrDevicePrefix(s)) return false
            return s.startsWith("/") || isWindowsDrivePath(s)
        }

        fun normalizeDisplay(file: File): String =
            file.path.replace('\\', '/')

        private fun extractMountTail(slashPath: String, mount: String): String? {
            val tail = when {
                slashPath == mount || slashPath == "/$mount" -> ""
                slashPath.startsWith("$mount/") -> slashPath.removePrefix("$mount/")
                slashPath.startsWith("/$mount/") -> slashPath.removePrefix("/$mount/")
                else -> return null
            }
            // 入口归一化尾巴：折叠重复斜杠与 "." 段（如 /ext//project/ → project；workspace/./a → a），
            // 下游 PathGuard 保持对前导斜杠/越界的硬拒绝，不在此二次设防。
            return tail.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        }
    }
}

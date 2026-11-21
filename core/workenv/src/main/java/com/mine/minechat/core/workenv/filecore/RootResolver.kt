package com.mine.minechat.core.workenv.filecore

import com.mine.minechat.core.model.WorkEnvFileEntry
import java.io.File

/** Mirrors the mounts exposed to file tools. The working directory only changes relative resolution. */
class RootResolver internal constructor(
    val workspace: File,
    val external: File?,
    val skills: File?,
    val rootfs: File,
    val tmp: File,
    val externalError: String?,
) {
    data class Resolved(
        val root: File,
        val rel: String,
        val prefix: String,
        val skills: Boolean = false,
    ) {
        internal val inWorkspace get() = prefix == WORKSPACE_PREFIX
    }

    internal fun resolve(cwd: String, raw: String): Resolved {
        val input = raw.trim().replace('\\', '/')
        val path = if (isExplicit(input)) input
            else cwd.trimEnd('/') + "/" + input
        val absolute = path.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        val mount = absolute.substringBefore('/')
        val rel = absolute.substringAfter('/', "")
        return when (mount) {
            "workspace" -> Resolved(workspace, rel, WORKSPACE_PREFIX)
            "ext" -> Resolved(
                external ?: throw WorkEnvFileException(externalError ?: "共享存储未挂载"), rel, "/ext/",
            )
            "skills" -> Resolved(
                skills ?: throw WorkEnvFileException("技能目录不可用"), rel, "/skills/", skills = true,
            )
            "tmp" -> Resolved(tmp, rel, "/tmp/")
            else -> Resolved(rootfs, absolute, "/")
        }
    }

    internal fun directory(raw: String): Pair<String, File>? {
        val input = raw.trim()
        if (!input.startsWith("/") || input.split('/').any { it == ".." } || '\u0000' in input || '\\' in input) return null
        val path = input.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/", prefix = "/")
        return runCatching {
            val resolved = resolve("/", path)
            val target = target(resolved)?.takeIf { it.isDirectory && it.canRead() } ?: return null
            path to target
        }.getOrNull()
    }

    internal fun target(path: Resolved): File? =
        if (path.rel.isEmpty()) path.root.canonicalFile else PathGuard.resolve(path.root, path.rel)

    companion object {
        private const val WORKSPACE_PREFIX = "/workspace/"
        private val explicitMounts = setOf("workspace", "ext", "skills")

        internal fun isExplicit(raw: String): Boolean {
            val path = raw.trim().replace('\\', '/')
            return path.startsWith("/") || path.substringBefore('/') in explicitMounts
        }

        internal fun prefix(entry: WorkEnvFileEntry, resolved: Resolved): WorkEnvFileEntry =
            entry.copy(relPath = resolved.prefix + entry.relPath)
    }
}

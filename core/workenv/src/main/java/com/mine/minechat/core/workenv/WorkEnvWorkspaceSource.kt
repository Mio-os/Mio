package com.mine.minechat.core.workenv

import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.workspace.WorkspaceFiles
import com.mine.minechat.core.domain.workspace.WorkspaceRun
import com.mine.minechat.core.domain.workspace.WorkspaceSource
import com.mine.minechat.core.domain.workspace.WorkspaceText
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.LinuxEnvStatus
import com.mine.minechat.core.workenv.filecore.PathGuard
import com.mine.minechat.core.workenv.filecore.RootResolver
import com.mine.minechat.core.workenv.linuxenv.RootfsDoctor
import com.mine.minechat.core.workenv.probe.CapabilityProbe.Companion.PROOT_EXEC_TOOL
import com.mine.minechat.core.workenv.probe.CapabilityProbe.Companion.PROOT_LOADER_TOOL
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class WorkEnvWorkspaceSource(
    private val engine: WorkEnvEngine,
    private val sessions: SessionRepository,
) : WorkspaceSource {
    override suspend fun open(sessionId: String, config: SessionConfig): WorkspaceRun? =
        openForRun(sessionId, config, temporary = false)

    override suspend fun openForRun(sessionId: String, config: SessionConfig, temporary: Boolean): WorkspaceRun? =
        withContext(Dispatchers.IO) {
            val roots = engine.roots(config.workenvId) ?: return@withContext null
            val (cwd, root) = roots.paths.directory(config.workspaceCwd) ?: return@withContext null
            WorkspaceRun(config, cwd, ProjectFiles(sessionId, config, roots.paths, root, cwd, temporary))
        }

    private inner class ProjectFiles(
        private val sessionId: String,
        private val binding: SessionConfig,
        private val paths: RootResolver,
        private val root: File,
        private val cwd: String,
        private val temporary: Boolean,
    ) : WorkspaceFiles {
        override suspend fun isCurrent(): Boolean = withContext(Dispatchers.IO) {
            val live = if (sessionId.isEmpty()) null else
                (sessions.getById(sessionId) ?: return@withContext false).config
            if (!temporary && live != null && (live.workenvId != binding.workenvId ||
                    live.workspaceBindingId != binding.workspaceBindingId ||
                    live.workspaceContext != binding.workspaceContext || live.workspaceCwd != binding.workspaceCwd)) return@withContext false
            val current = engine.roots(binding.workenvId) ?: return@withContext false
            current.paths.directory(cwd)?.second == root
        }

        override suspend fun directoryFor(path: String): String? = withContext(Dispatchers.IO) {
            val resolved = runCatching { paths.resolve(cwd, path) }.getOrNull() ?: return@withContext null
            if (resolved.skills) return@withContext null
            val target = runCatching {
                paths.target(resolved)
            }.getOrNull()
                ?: return@withContext null
            if (!PathGuard.isInside(root, target)) return@withContext null
            val directory = if (target.isDirectory) target else target.parentFile
            directory?.takeIf { PathGuard.isInside(root, it) }?.let { PathGuard.relativeTo(root, it) }
        }

        override suspend fun directories(path: String, limit: Int): List<String> = withContext(Dispatchers.IO) {
            val directory = resolve(path) ?: return@withContext emptyList()
            runCatching {
                java.nio.file.Files.newDirectoryStream(directory.toPath()).use { entries ->
                    entries.asSequence().filter { java.nio.file.Files.isDirectory(it) }
                        .map { it.fileName.toString() }.take(limit).sorted().toList()
                }
            }.getOrDefault(emptyList())
        }

        override suspend fun read(path: String, limit: Int): WorkspaceText? = withContext(Dispatchers.IO) {
            val file = resolve(path)?.takeIf { it.isFile && it.length() <= limit } ?: return@withContext null
            runCatching {
                val bytes = ByteArray(file.length().toInt() + 1)
                val size = file.inputStream().use { stream ->
                    var size = 0
                    while (size < bytes.size) {
                        val count = stream.read(bytes, size, bytes.size - size)
                        if (count < 0) break
                        size += count
                    }
                    size
                }
                if (size == bytes.size || (0 until size).any { bytes[it] == 0.toByte() }) return@runCatching null
                val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, 0, size)).toString()
                WorkspaceText(PathGuard.relativeTo(root, file), text.removePrefix("\uFEFF"))
            }.getOrNull()
        }

        override suspend fun exists(path: String): Boolean = withContext(Dispatchers.IO) {
            resolve(path)?.isFile == true
        }

        override suspend fun environment(tools: Set<String>): String = withContext(Dispatchers.IO) {
            val current = engine.roots(binding.workenvId) ?: return@withContext ""
            val capabilities = buildList {
                if (tools.any { it in FILE_TOOLS }) {
                    add("文件根=/workspace")
                    if (current.external != null) add("扩展根=/ext")
                    if (engine.skillsDir != null) add("全局技能根=/skills")
                }
                val containerTools = tools.intersect(CONTAINER_TOOLS)
                if (containerTools.isNotEmpty() &&
                    engine.locator.locate(PROOT_EXEC_TOOL)?.canExecute() == true &&
                    engine.locator.locate(PROOT_LOADER_TOOL)?.canExecute() == true &&
                    engine.envDirFor(binding.workenvId)?.let { RootfsDoctor.check(it) is LinuxEnvStatus.Installed } == true
                ) add("${containerTools.sorted().joinToString("/")}=proot Linux，Shell=sh")
                if ("workenv_native_shell" in tools && current.extension.nativeShell &&
                    current.external != null
                ) add("workenv_native_shell=Android，Shell=sh（需审批）")
            }
            if (capabilities.isEmpty()) "" else (listOf("默认工作目录=$cwd") + capabilities).joinToString("，")
        }

        private fun resolve(path: String): File? =
            if (path.isEmpty()) root else runCatching { PathGuard.resolve(root, path) }.getOrNull()
    }

    private companion object {
        val FILE_TOOLS = setOf(
            "workenv_list_files", "workenv_read_file", "workenv_write_file", "workenv_edit_file",
            "workenv_delete_file", "workenv_move_file", "workenv_glob", "workenv_grep",
        )
        val CONTAINER_TOOLS = setOf("workenv_shell", "workenv_bg_run")
    }
}

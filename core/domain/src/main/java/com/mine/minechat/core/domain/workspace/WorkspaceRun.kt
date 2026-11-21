package com.mine.minechat.core.domain.workspace

import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface WorkspaceSource {
    suspend fun open(sessionId: String, config: SessionConfig): WorkspaceRun?

    suspend fun openForRun(sessionId: String, config: SessionConfig, temporary: Boolean): WorkspaceRun? =
        open(sessionId, config)
}

interface WorkspaceFiles {
    suspend fun directoryFor(path: String): String?
    suspend fun directories(path: String, limit: Int): List<String>
    suspend fun read(path: String, limit: Int): WorkspaceText?
    suspend fun exists(path: String): Boolean = false
    suspend fun isCurrent(): Boolean
    suspend fun environment(tools: Set<String>): String
}

data class WorkspaceText(val path: String, val content: String)

internal data class WorkspaceInstructions(
    val selected: List<ProjectInstruction> = emptyList(),
    val omitted: List<ProjectInstruction> = emptyList(),
)

class WorkspaceRun(
    val config: SessionConfig,
    val cwd: String,
    val files: WorkspaceFiles,
) {
    private val mutex = Mutex()
    private val pending = linkedSetOf<String>()
    private var active = emptyList<String>()
    private val documents = mutableMapOf<String, List<ProjectInstruction>>()
    private val skillDirectories = mutableMapOf<String, List<WorkspaceSkill>>()
    private var sent = emptySet<String>()
    private var families = emptySet<InstructionFamily>()
    private var budget = MAX_PROJECT_INSTRUCTION_BYTES

    fun virtualPath(path: String): String = cwd.trimEnd('/') + "/" + path

    suspend fun touch(paths: List<String>, beforeWrite: Boolean): Boolean {
        if (!config.workspaceContext) return false
        val directories = paths.mapNotNull { files.directoryFor(it) }.distinct()
        if (directories.isEmpty()) return false
        return mutex.withLock {
            pending.addAll(directories)
            beforeWrite && budgetedInstructions(directories, families, budget).selected.any { it.file.path !in sent }
        }
    }

    internal suspend fun instructions(
        requested: Set<InstructionFamily>,
        maxBytes: Int,
    ): WorkspaceInstructions = mutex.withLock {
        families = requested
        budget = maxBytes
        if (pending.isNotEmpty()) {
            active = pending.toList()
            pending.clear()
        }
        budgetedInstructions(active, requested, maxBytes)
    }

    suspend fun markSent(paths: Set<String>) = mutex.withLock { sent = paths }

    suspend fun inspectRoot(): WorkspaceInstructionInspection {
        val notes = mutableListOf<WorkspaceInstructionNotice>()
        val documents = readProjectInstructions(files, "", notes)
        return WorkspaceInstructionInspection(documents, notes)
    }

    suspend fun scopes(): List<String> = mutex.withLock {
        workspaceScopes((pending.ifEmpty { active }).toList())
    }

    suspend fun skillsAt(directory: String, discover: suspend () -> List<WorkspaceSkill>): List<WorkspaceSkill> =
        mutex.withLock { skillDirectories.getOrPut(directory) { discover() } }

    private suspend fun budgetedInstructions(
        directories: List<String>,
        requested: Set<InstructionFamily>,
        maxBytes: Int,
    ): WorkspaceInstructions {
        if (!config.workspaceContext || requested.isEmpty()) return WorkspaceInstructions()
        val available = workspaceScopes(directories).flatMap { directory ->
            documents.getOrPut(directory) { readProjectInstructions(files, directory) }
                .filter { it.family in requested }
        }
        val unique = linkedMapOf<Pair<InstructionFamily, String>, ProjectInstruction>()
        for (doc in available) {
            val key = doc.family to doc.file.path
            val existing = unique[key]
            unique[key] = if (existing == null) doc else existing.copy(scopes = existing.scopes + doc.scopes)
        }
        var left = maxBytes.coerceIn(0, MAX_PROJECT_INSTRUCTION_BYTES)
        val included = mutableSetOf<String>()
        for (doc in unique.values.sortedBy { it.imported }) {
            val size = doc.file.content.toByteArray(Charsets.UTF_8).size + 128
            if (doc.file.path in included || size > left) continue
            left -= size
            included += doc.file.path
        }
        val (selected, omitted) = unique.values.partition { it.file.path in included }
        return WorkspaceInstructions(selected, omitted)
    }
}

fun workspaceScopes(directories: List<String>): List<String> = buildSet {
    add("")
    for (directory in directories) {
        var path = ""
        for (segment in directory.split('/').filter(String::isNotBlank)) {
            path = if (path.isEmpty()) segment else "$path/$segment"
            add(path)
        }
    }
}.sortedWith(compareBy<String> { if (it.isEmpty()) 0 else it.count { c -> c == '/' } + 1 }.thenBy { it })

fun workspacePath(directory: String, name: String): String =
    if (directory.isEmpty()) name else "$directory/$name"

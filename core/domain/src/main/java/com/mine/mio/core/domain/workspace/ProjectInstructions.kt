package com.mine.mio.core.domain.workspace

internal const val MAX_PROJECT_INSTRUCTION_BYTES = 64 * 1024
private const val MAX_DOCUMENT_BYTES = 32 * 1024
private const val MAX_IMPORT_DEPTH = 4
private const val MAX_DOCUMENTS_PER_DIRECTORY = 24

enum class InstructionFamily { GEMINI, CLAUDE, CLAUDE_LOCAL, AGENTS }

data class ProjectInstruction(
    val family: InstructionFamily,
    val scopes: Set<String>,
    val file: WorkspaceText,
    val imported: Boolean = false,
)

data class WorkspaceInstructionNotice(val path: String, val reason: Reason) {
    enum class Reason { OVERRIDDEN, UNREADABLE, IMPORT_LIMIT }
}

data class WorkspaceInstructionInspection(
    val documents: List<ProjectInstruction>,
    val notices: List<WorkspaceInstructionNotice>,
)

internal suspend fun readProjectInstructions(
    files: WorkspaceFiles,
    directory: String,
    notices: MutableList<WorkspaceInstructionNotice>? = null,
): List<ProjectInstruction> =
    buildList {
        for (family in InstructionFamily.entries) {
            val names = when (family) {
                InstructionFamily.GEMINI -> listOf("GEMINI.md")
                InstructionFamily.CLAUDE -> listOf("CLAUDE.md", ".claude/CLAUDE.md")
                InstructionFamily.CLAUDE_LOCAL -> listOf("CLAUDE.local.md")
                InstructionFamily.AGENTS -> listOf("AGENTS.override.md", "AGENTS.md")
            }
            var selected: WorkspaceText? = null
            for (name in names) {
                val path = workspacePath(directory, name)
                if (selected != null) {
                    if (notices != null && files.exists(path)) {
                        notices += WorkspaceInstructionNotice(path, WorkspaceInstructionNotice.Reason.OVERRIDDEN)
                    }
                    continue
                }
                selected = files.read(path, MAX_DOCUMENT_BYTES)?.takeIf { it.content.isNotBlank() }
                if (selected == null && notices != null && files.exists(path)) {
                    notices += WorkspaceInstructionNotice(path, WorkspaceInstructionNotice.Reason.UNREADABLE)
                }
            }
            val root = selected ?: continue
            val visited = mutableSetOf(root.path)
            add(ProjectInstruction(family, setOf(directory), root))
            if (family != InstructionFamily.AGENTS) {
                addAll(readImports(files, root, 0, visited, notices).map {
                    ProjectInstruction(family, setOf(directory), it, imported = true)
                })
            }
        }
    }

private suspend fun readImports(
    files: WorkspaceFiles,
    source: WorkspaceText,
    depth: Int,
    visited: MutableSet<String>,
    notices: MutableList<WorkspaceInstructionNotice>?,
): List<WorkspaceText> {
    val base = source.path.substringBeforeLast('/', "")
    return buildList {
        for (reference in importReferences(source.content)) {
            val path = workspacePath(base, reference)
            if (depth >= MAX_IMPORT_DEPTH || visited.size >= MAX_DOCUMENTS_PER_DIRECTORY) {
                notices?.add(WorkspaceInstructionNotice(path, WorkspaceInstructionNotice.Reason.IMPORT_LIMIT))
                break
            }
            val file = files.read(path, MAX_DOCUMENT_BYTES)
            if (file == null) {
                notices?.add(WorkspaceInstructionNotice(path, WorkspaceInstructionNotice.Reason.UNREADABLE))
                continue
            }
            if (!visited.add(file.path)) continue
            add(file)
            addAll(readImports(files, file, depth + 1, visited, notices))
        }
    }
}

private val referenceToken = Regex("""(?:^|\s)@((?:\\ |[\p{L}\p{N}_./-])+)(?=\s|$)""")
private val inlineCode = Regex("`+[^`]*`+")

private fun importReferences(content: String): Sequence<String> = sequence {
    var fence: Char? = null
    for (line in content.lineSequence()) {
        val text = line.trimStart()
        val delimiter = text.firstOrNull()?.takeIf { text.startsWith(it.toString().repeat(3)) }
        if (delimiter == '`' || delimiter == '~') {
            if (fence == null) fence = delimiter else if (fence == delimiter) fence = null
            continue
        }
        if (fence != null || line.startsWith("    ") || line.startsWith('\t')) continue
        for (match in referenceToken.findAll(text.replace(inlineCode, ""))) {
            val path = match.groupValues[1].replace("\\ ", " ")
            if (!path.startsWith('/') && (path.contains('/') || path.contains('.'))) yield(path)
        }
    }
}

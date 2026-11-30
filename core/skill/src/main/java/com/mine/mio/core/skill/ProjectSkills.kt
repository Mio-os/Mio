package com.mine.mio.core.skill

import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.domain.workspace.WorkspaceSkill
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.workspace.workspacePath
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

class ProjectSkills(
    private val trustStore: com.mine.mio.core.domain.workspace.WorkspaceTrustStore? = null,
) : WorkspaceSkillSource {
    override suspend fun list(run: WorkspaceRun): List<WorkspaceSkill> {
        if (!run.config.workspaceContext || !run.files.isCurrent()) return emptyList()
        return run.scopes().asReversed().flatMap { scope ->
            run.skillsAt(scope) { discover(run, scope) }
        }.distinctBy { it.manifest }.take(MAX_BUNDLES)
    }

    private suspend fun discover(run: WorkspaceRun, scope: String): List<WorkspaceSkill> = buildList {
        for (layout in layouts) {
            val base = workspacePath(scope, layout)
            val bundles = run.files.directories(base, MAX_BUNDLES).map { workspacePath(base, it) }
            val locations = if (layout == ".gemini/skills") listOf(base) + bundles else bundles
            for (location in locations) {
                val manifest = run.files.read("$location/SKILL.md", MAX_MANIFEST_BYTES) ?: continue
                val metadata = metadata(manifest.content) ?: continue
                if (trustStore != null) {
                    val hash = com.mine.mio.core.domain.workspace.WorkspaceHashes.sha256Hex(manifest.content)
                    val state = trustStore.checkOrRegister(scope, manifest.path, hash, "SKILL")
                    if (state != com.mine.mio.core.domain.workspace.WorkspaceTrustState.TRUSTED) continue
                }
                add(WorkspaceSkill(metadata.first, metadata.second, "project:$location", manifest.path, scope))
                if (size >= MAX_BUNDLES) return@buildList
            }
        }
    }

    private fun metadata(content: String): Pair<String, String>? {
        val lines = content.lineSequence().iterator()
        if (!lines.hasNext() || lines.next().trimEnd() != "---") return null
        var closed = false
        val header = buildString {
            for (line in lines) {
                if (line.trimEnd() == "---") {
                    closed = true
                    break
                }
                appendLine(line)
            }
        }
        if (!closed) return null
        val options = LoaderOptions().apply {
            maxAliasesForCollections = 0
            nestingDepthLimit = 10
            codePointLimit = MAX_MANIFEST_BYTES
        }
        val fields = runCatching { Yaml(SafeConstructor(options)).load<Any?>(header) as? Map<*, *> }
            .getOrNull() ?: return null
        val name = (fields["name"] as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: return null
        val description = (fields["description"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return name to description.replace(Regex("\\s+"), " ").take(1024)
    }

    private companion object {
        val layouts = listOf(".agents/skills", ".claude/skills", ".gemini/skills", ".opencode/skills")
        const val MAX_BUNDLES = 96
        const val MAX_MANIFEST_BYTES = 64 * 1024
    }
}

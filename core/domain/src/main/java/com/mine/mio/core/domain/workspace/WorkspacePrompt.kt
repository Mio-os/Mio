package com.mine.mio.core.domain.workspace

import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.TavernPreset
import java.util.UUID

// 工作区指令渲染预算配置：取代原本写死的 windowTokens / 4。
data class WorkspacePromptConfig(
    val budgetDivisor: Int = 4,
    val fallbackMaxBytes: Int = MAX_PROJECT_INSTRUCTION_BYTES,
)

class WorkspacePrompt private constructor(
    val preset: TavernPreset,
    private val marker: Regex,
    private val run: WorkspaceRun?,
    private val skills: WorkspaceSkillSource?,
    private val globalSkills: SkillRepository?,
    private val config: WorkspacePromptConfig = WorkspacePromptConfig(),
    val hasExplicitEnvironmentMacro: Boolean = false,
    val deferredEnvironmentPlaceholder: String = "",
) {
    suspend fun render(
        messages: List<PromptMessage>,
        tools: Set<String>,
        windowTokens: Int = 0,
    ): List<PromptMessage> {
        val matched = messages.flatMap { message ->
            message.texts.flatMap { marker.findAll(it).map { match -> match.groupValues[1] }.toList() }
        }.toSet()
        if (matched.isEmpty()) {
            run?.instructions(emptySet(), 0)
            run?.markSent(emptySet())
            return messages
        }
        val current = run?.takeIf { it.files.isCurrent() }
        val families = if ("project_instructions" in matched) InstructionFamily.entries.toSet() else
            matched.mapNotNull { familyFor(it) }.toSet()
        val divisor = config.budgetDivisor.coerceAtLeast(1)
        val budget = if (windowTokens > 0) windowTokens / divisor else config.fallbackMaxBytes
        val documents = current?.instructions(families, budget) ?: WorkspaceInstructions()
        val environment = if ("executionenvironment" in matched) current?.files?.environment(tools).orEmpty() else ""
        val skillCatalog = if ("skill" in matched && globalSkills != null) {
            SkillCatalogBuilder.build(globalSkills, current?.let { skills?.list(it) }.orEmpty())
        } else ""
        val paths = hashSetOf<String>()
        val contents = hashSetOf<String>()
        val reported = hashSetOf<String>()
        val output = messages.mapNotNull { message ->
            if (message.texts.none { marker.containsMatchIn(it) }) return@mapNotNull message
            val texts = message.texts.map { text ->
                marker.replace(text) { match ->
                    when (val name = match.groupValues[1]) {
                        "cwd" -> current?.cwd.orEmpty()
                        "executionenvironment" -> environment
                        "skill" -> skillCatalog
                        else -> renderDocuments(documents, familyFor(name), paths, contents, reported)
                    }
                }.replace(EXCESS_BLANK_LINES, "\n\n").trim()
            }
            if (texts.all(String::isBlank) && message.images.isEmpty() && message.videos.isEmpty() &&
                message.toolCalls.isEmpty() && message.toolCallId == null &&
                message.nativeBlocks.isEmpty() && message.reasoning.isEmpty()
            ) null else message.copy(texts = texts)
        }
        current?.markSent(documents.selected.filter { it.file.path in paths || it.file.content.trim() in contents }
            .mapTo(hashSetOf()) { it.file.path })
        return output
    }

    private fun renderDocuments(
        documents: WorkspaceInstructions,
        family: InstructionFamily?,
        paths: MutableSet<String>,
        contents: MutableSet<String>,
        reported: MutableSet<String>,
    ): String = buildList {
        documents.selected.filter { family == null || it.family == family }.forEach { doc ->
            if (paths.add(doc.file.path) && contents.add(doc.file.content.trim())) {
                val scopes = doc.scopes.joinToString { it.ifEmpty { "." } }
                add("项目指令 ${doc.file.path}（适用目录 $scopes；同层 AGENTS > CLAUDE > GEMINI，更深目录优先）\n${doc.file.content}")
            }
        }
        val omitted = documents.omitted.filter {
            (family == null || it.family == family) && reported.add(it.file.path)
        }
        if (omitted.isNotEmpty()) add("因上下文预算省略的项目指令：${omitted.take(8).joinToString { it.file.path }}")
    }.joinToString("\n\n")

    companion object {
        private val EXCESS_BLANK_LINES = Regex("""\n{3,}""")
        private val macro = Regex(
            """(?<!\\)\{\{\s*(project_instructions|project_agents|project_claude|project_gemini|cwd|executionEnvironment|skill)\s*\}\}""",
            RegexOption.IGNORE_CASE,
        )

        internal fun place(
            preset: TavernPreset,
            run: WorkspaceRun?,
            skills: WorkspaceSkillSource?,
            globalSkills: SkillRepository?,
            config: WorkspacePromptConfig = WorkspacePromptConfig(),
        ): WorkspacePrompt? {
            val placements = enabledTextEntries(preset).filter { macro.containsMatchIn(it.content) }
            if (placements.isEmpty()) return null
            val key = "MCWS" + UUID.randomUUID().toString().replace("-", "")
            var hasExplicitEnv = false
            val entries = preset.entries.map { entry ->
                if (entry !in placements) entry else entry.copy(content = macro.replace(entry.content) {
                    val name = it.groupValues[1].lowercase()
                    if (name == "executionenvironment" || name == "cwd") hasExplicitEnv = true
                    if (name == "skill" && run?.config?.workspaceContext != true) it.value else "${key}_${name}_END"
                })
            }
            return WorkspacePrompt(
                preset = preset.copy(entries = entries),
                marker = Regex("${key}_([a-z_]+)_END"),
                run = run,
                skills = skills,
                globalSkills = globalSkills,
                config = config,
                hasExplicitEnvironmentMacro = hasExplicitEnv,
                deferredEnvironmentPlaceholder = "${key}_executionenvironment_END",
            )
        }

        // 无显式宏（默认预设或无预设纯 Agent 模式）时，供 WorkspaceEnvironmentContributor 延迟渲染使用：
        // 仅当某步 offeredTools 实际含 workenv_* 工具时由 render() 动态展开，未开工具自动丢弃零占位。
        internal fun forDeferredEnvironment(
            preset: TavernPreset = TavernPreset(id = "", name = "", entries = emptyList()),
            run: WorkspaceRun?,
            config: WorkspacePromptConfig = WorkspacePromptConfig(),
        ): WorkspacePrompt? {
            if (run == null) return null
            val key = "MCWS" + UUID.randomUUID().toString().replace("-", "")
            return WorkspacePrompt(
                preset = preset,
                marker = Regex("${key}_([a-z_]+)_END"),
                run = run,
                skills = null,
                globalSkills = null,
                config = config,
                hasExplicitEnvironmentMacro = false,
                deferredEnvironmentPlaceholder = "${key}_executionenvironment_END",
            )
        }

        fun instructionFamilies(preset: TavernPreset): Set<InstructionFamily> {
            val names = enabledTextEntries(preset).flatMap { entry ->
                macro.findAll(entry.content).map { it.groupValues[1].lowercase() }.toList()
            }
            return if ("project_instructions" in names) InstructionFamily.entries.toSet()
            else names.mapNotNull(::familyFor).toSet()
        }

        private fun enabledTextEntries(preset: TavernPreset) =
            preset.entries.filter { it.enabled && it.mounted && !it.marker }

        private fun familyFor(name: String): InstructionFamily? = when (name) {
            "project_agents" -> InstructionFamily.AGENTS
            "project_claude" -> InstructionFamily.CLAUDE
            "project_gemini" -> InstructionFamily.GEMINI
            else -> null
        }
    }
}

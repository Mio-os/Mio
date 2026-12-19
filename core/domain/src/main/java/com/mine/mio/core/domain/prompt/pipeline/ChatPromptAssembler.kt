package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.automation.actionFor
import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.context.ContextViewProjector
import com.mine.mio.core.domain.context.ContextViewState
import com.mine.mio.core.domain.context.ContextViewStore
import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.harness.HarnessScopeMatch
import com.mine.mio.core.domain.harness.PromptAssembleInvocation
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.prompt.card.AssistantCardMapper
import com.mine.mio.core.domain.prompt.macro.MacroProviderRegistry
import com.mine.mio.core.domain.prompt.macro.MemoryMacroProvider
import com.mine.mio.core.domain.prompt.macro.SkillMacroProvider
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.domain.workspace.WorkspacePromptConfig
import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.workspace.WorkspaceSource
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.observability.FlowModules
import com.mine.mio.core.model.observability.FlowPhase
import com.mine.mio.core.model.observability.FlowPorts
import kotlinx.coroutines.flow.first

// 组装产物：注入后的消息与工作区延迟渲染句柄。
data class AssembledPrompt(
    val messages: List<PromptMessage>,
    val workspacePrompt: WorkspacePrompt? = null,
)

// 单轨统一上下文编译器：
// 1. 始终以显式可视化预设为指令骨架（未绑定自动回落内置默认预设，零暗箱隐式注入）；
// 2. 业务宏（记忆 6 宏 / 技能目录 / 外部插件宏）全部经 MacroProviderRegistry 按需懒求值；
// 3. 外层经 HarnessEvents.PROMPT_ASSEMBLE 洋葱中间件开放接管，末段经 PromptContributor 做净化与显式插件扩展；
// 4. 彻底移除世界书与发包侧历史正则。
class ChatPromptAssembler(
    private val presetRepo: PresetRepository? = null,
    private val settingsRepo: UserProfileRepository,
    private val modelRepo: ModelRepository,
    private val memoryRepo: MemoryRepository? = null,
    private val skillRepo: SkillRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val workspaceSource: WorkspaceSource? = null,
    private val workspaceSkills: WorkspaceSkillSource? = null,
    private val automation: AutomationRepository? = null,
    private val contextViewStore: ContextViewStore? = null,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
    private val pipelineRegistryProvider: () -> TurnPipelineRegistry? = { pipelineRegistry },
    private val harnessEventsProvider: () -> HarnessEventBus? = { null },
    private val macroProvidersProvider: () -> MacroProviderRegistry? = { null },
    private val workspacePromptConfig: WorkspacePromptConfig = WorkspacePromptConfig(),
    private val flowHub: FlowTelemetryHub = FlowTelemetryHub.shared,
) {
    private val fallbackSanitizer = ProjectSkillHistoryContributor()
    private val fallbackMemoryProvider = memoryRepo?.let { MemoryMacroProvider(it, sessionRepo) }
    private val fallbackSkillProvider = skillRepo?.let { SkillMacroProvider(it) }

    suspend fun storyAction(sessionId: String, assistant: Assistant, config: SessionConfig?): AutomationTask? =
        config?.presetId?.takeIf { it.isNotBlank() }?.let { presetId ->
            automation?.actionFor(AutomationAction.STORY_SCENE, sessionId, assistant.id.orEmpty(), presetId)
        }

    suspend fun openWorkspace(sessionId: String, config: SessionConfig, temporary: Boolean = false): WorkspaceRun? =
        workspaceSource?.openForRun(sessionId, config, temporary)

    suspend fun assemble(
        assistant: Assistant,
        sessionConfig: SessionConfig?,
        modelWireId: String,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        sessionId: String? = null,
        thinkingPassback: Boolean = true,
        systemPromptOverride: String = "",
        toolNames: Set<String> = emptySet(),
        beforeRunKnowledge: (suspend (knowledgeBaseId: String, input: String) -> String)? = null,
        workspace: WorkspaceRun? = null,
        deferWorkspace: Boolean = false,
        storyAction: AutomationTask? = null,
        requireSelectedPreset: Boolean = false,
        runId: String? = null,
        parentSessionId: String? = null,
    ): AssembledPrompt {
        val (inputText, images) = ChatInputMapper.userInputOf(userInput)
        val videos = ChatInputMapper.videosOf(userInput)
        val rawWindow = ChainWindow.promptWindow(history)
        val viewState = if (contextViewStore != null && !sessionId.isNullOrBlank()) {
            contextViewStore.get(sessionId)
        } else {
            ContextViewState.EMPTY
        }
        val visibleWindow = ContextViewProjector.project(rawWindow, viewState)
        val hist = buildList {
            addAll(ChatInputMapper.historyOf(visibleWindow, thinkingPassback))
            if (inputText.isNotBlank() || images.isNotEmpty() || videos.isNotEmpty()) {
                add(PipelineHistoryMessage("user", inputText, images = images, videos = videos))
            }
        }

        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig)
        val payload = resolveActivePreset(cfg.presetId)
        if (requireSelectedPreset) {
            check(payload.source == PromptRouteResolver.PayloadSource.CONFIG) { "步骤绑定的预设已删除" }
        }

        val knowledgeQuery = if (userInput.isEmpty()) hist.lastOrNull { it.role == "user" }?.content.orEmpty()
            else inputText
        val effectiveWorkspacePrompt = WorkspacePrompt.place(
            payload.preset, workspace, workspaceSkills, skillRepo, workspacePromptConfig,
        )
        val contributionContext = PromptContributionContext(
            sessionId = sessionId,
            assistant = assistant,
            config = cfg,
            modelWireId = modelWireId,
            history = visibleWindow,
            userInputText = knowledgeQuery,
            toolNames = toolNames,
            systemPromptOverride = systemPromptOverride,
            workspace = workspace,
        )
        val contributors = activeContributors(sessionId, assistant.id, runId, cfg.enabledHooks)
        val referencedMacros = extractReferencedMacros(payload.preset, systemPromptOverride)
        val extraMacros = resolveRegisteredMacros(
            context = contributionContext,
            sessionId = sessionId,
            assistantId = assistant.id,
            runId = runId,
            referencedMacros = referencedMacros,
        )
        val invocation = PromptAssembleInvocation(
            context = contributionContext,
            runId = runId,
            systemPromptOverride = systemPromptOverride,
            extraMacros = extraMacros,
        )

        val coreAssemble: suspend (PromptAssembleInvocation) -> AssembledPrompt = { current ->
            val profile = settingsRepo.userProfile.first()
            val basePreset = effectiveWorkspacePrompt?.preset ?: payload.preset
            val storyMacro = PresetTextSlot.place(basePreset, "story_memory")
            val placedPreset = storyMacro?.preset ?: basePreset
            val knowledgeMacro = if (beforeRunKnowledge != null && cfg.knowledgeBaseId.isNotBlank() && knowledgeQuery.isNotBlank()) {
                PresetTextSlot.place(placedPreset, "knowledge_retrieval")
            } else null
            val config = configOf(
                modelWireId = modelWireId,
                profile = profile,
                systemPromptOverride = current.systemPromptOverride,
                toolNames = toolNames,
                extraMacros = current.extraMacros,
            )
            val card = cardOf(assistant)
            val activePreset = knowledgeMacro?.preset ?: placedPreset
            PromptFlowProbes.emitContextSources(
                flowHub = flowHub,
                sessionId = sessionId,
                parentSessionId = parentSessionId,
                runId = runId,
                card = card,
                preset = activePreset,
                history = hist,
                extraMacros = current.extraMacros,
                toolNames = toolNames,
            )
            val result = PromptBuilder.build(
                card = card,
                preset = activePreset,
                history = hist,
                config = config,
            )
            val withKnowledge = if (knowledgeMacro != null && beforeRunKnowledge != null) {
                flowHub.withFlow(
                    from = FlowModules.KNOWLEDGE,
                    to = FlowModules.PROMPT,
                    label = "知识库检索注入",
                    sessionId = sessionId,
                    parentSessionId = parentSessionId,
                    runId = runId,
                    fromPort = FlowPorts.KNOWLEDGE_SEARCH,
                    toPort = FlowPorts.BUS_KNOWLEDGE,
                    subTarget = "context.knowledge",
                ) { handle ->
                    val expanded = knowledgeMacro.expand(result.messages) { beforeRunKnowledge(cfg.knowledgeBaseId, knowledgeQuery) }
                    handle.finish(FlowPhase.OK, label = "知识库检索完成", count = expanded.size.toLong())
                    expanded
                }
            } else result.messages
            val withStory = storyMacro?.expand(withKnowledge) {
                if (storyAction == null) "" else StorySceneMemory.context(history, knowledgeQuery)
            } ?: withKnowledge
            val contributed = PromptContributionRunner.apply(
                base = ChatInputMapper.toPromptMessages(withStory),
                context = current.context,
                contributors = contributors,
            )
            val rendered = if (deferWorkspace) contributed
            else effectiveWorkspacePrompt?.render(contributed, toolNames) ?: contributed
            AssembledPrompt(
                messages = rendered,
                workspacePrompt = effectiveWorkspacePrompt.takeIf { deferWorkspace },
            )
        }

        val eventBus = harnessEventsProvider()
        return if (eventBus != null) {
            eventBus.waterfall(
                key = HarnessEvents.PROMPT_ASSEMBLE,
                input = invocation,
                match = HarnessScopeMatch(sessionId = sessionId, assistantId = assistant.id, runId = runId),
                terminal = coreAssemble,
            )
        } else {
            coreAssemble(invocation)
        }
    }

    private suspend fun resolveActivePreset(configPresetId: String): PromptRouteResolver.Payload =
        PromptRouteResolver.resolvePreset(
            configPresetId = configPresetId,
            lookup = { id -> presetRepo?.getById(id) },
            builtin = { presetRepo?.getById(BUILTIN_PRESET_ID) ?: DefaultPresetFactory.createMinimal() },
        )

    private suspend fun resolveRegisteredMacros(
        context: PromptContributionContext,
        sessionId: String?,
        assistantId: String?,
        runId: String?,
        referencedMacros: Set<String>,
    ): Map<String, String> {
        val registry = macroProvidersProvider()
        val out = LinkedHashMap<String, String>()
        // 若直接传入 repo（如独立单测未走 Koin 插件装配）且注册表尚未托管，则走同源 Builtin MacroProvider 按需补齐。
        if (fallbackMemoryProvider != null && registry?.hasProvider(MemoryMacroProvider.ID) != true &&
            fallbackMemoryProvider.macroNames.any { it in referencedMacros }
        ) {
            out.putAll(fallbackMemoryProvider.resolve(context))
        }
        if (fallbackSkillProvider != null && registry?.hasProvider(SkillMacroProvider.ID) != true &&
            fallbackSkillProvider.macroNames.any { it in referencedMacros }
        ) {
            out.putAll(fallbackSkillProvider.resolve(context))
        }
        if (registry != null) {
            out.putAll(registry.resolveAll(context, sessionId, assistantId, runId, referencedMacros))
        }
        return out
    }

    private fun extractReferencedMacros(preset: TavernPreset, systemPromptOverride: String): Set<String> {
        val out = HashSet<String>()
        fun scan(text: String) {
            if (text.isEmpty() || "{{" !in text) return
            MACRO_NAME_SCAN.findAll(text).forEach { m ->
                out += m.groupValues[1].lowercase()
            }
        }
        scan(systemPromptOverride)
        preset.entries.forEach { entry ->
            if (entry.mounted && entry.enabled && !entry.marker) scan(entry.content)
        }
        return out
    }

    private fun activeContributors(
        sessionId: String?,
        assistantId: String?,
        runId: String?,
        enabledHooks: List<String> = emptyList(),
    ): List<PromptContributor> {
        val registered = pipelineRegistryProvider()?.promptContributors(sessionId, assistantId, runId, enabledHooks).orEmpty()
        return if (registered.any { it.id == ProjectSkillHistoryContributor.ID }) registered
        else registered + fallbackSanitizer
    }

    // 静态前缀指纹：仅当影响静态前缀的输入变化时变动（已剔除世界书与显示正则，防无关改动打穿 KV 缓存）。
    suspend fun prefixRevision(
        assistant: Assistant,
        sessionConfig: SessionConfig?,
        modelWireId: String,
        systemPromptOverride: String = "",
        sessionId: String? = null,
        runId: String? = null,
    ): Any {
        val profile = settingsRepo.userProfile.first()
        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig)
        val preset = resolveActivePreset(cfg.presetId).preset
        val viewRev = if (contextViewStore != null && !sessionId.isNullOrBlank()) {
            contextViewStore.get(sessionId).revision
        } else 0L
        val contributorRevs = activeContributors(sessionId, assistant.id, runId, cfg.enabledHooks).mapNotNull { contributor ->
            contributor.prefixRevision(sessionId, assistant, cfg, modelWireId)?.let { contributor.id to it }
        }
        return PrefixRevisionKey(
            card = cardOf(assistant),
            config = cfg,
            modelWireId = modelWireId,
            systemPromptOverride = systemPromptOverride,
            profile = profile,
            preset = preset,
            contextViewRevision = viewRev,
            contributorRevisions = contributorRevs,
        )
    }

    private fun configOf(
        modelWireId: String,
        profile: UserProfile,
        systemPromptOverride: String = "",
        toolNames: Set<String> = emptySet(),
        extraMacros: Map<String, String> = emptyMap(),
    ) = PipelineConfig(
        cardRequire = emptyList(),
        model = modelWireId,
        userName = profile.name,
        persona = profile.persona,
        systemPromptOverride = systemPromptOverride,
        toolNames = toolNames,
        extraMacros = extraMacros,
    )

    suspend fun applyEditReceipt(
        assistant: Assistant?,
        modelId: String,
        sessionId: String,
        history: List<ChatMessage>,
        parts: List<ChatMessagePart>,
        newText: String,
    ): List<ChatMessagePart> {
        val profile = settingsRepo.userProfile.first()
        val resolvedModelId = modelId
        val resolved = modelRepo.getById(resolvedModelId)
        val modelName = resolved?.displayName ?: resolvedModelId
        val evaluator = DisplayMacroEvaluator()
        evaluator.update(
            assistantName = assistant?.name.orEmpty(),
            userName = profile.name,
            persona = profile.persona,
            modelName = modelName,
            chatId = sessionId,
            messages = history,
        )
        val baked = evaluator.eval(newText)
        val textLayer = listOf(ChatMessagePart.Text(baked))
        val result = mutableListOf<ChatMessagePart>()
        var spliced = false
        for (part in parts) {
            val isTextLayer = part is ChatMessagePart.Text || part is ChatMessagePart.A2ui
            if (isTextLayer) {
                if (!spliced) {
                    result.addAll(textLayer)
                    spliced = true
                }
            } else if (!StorySceneMemory.isSubmission(part) && part !is ChatMessagePart.NativeState) {
                result.add(part)
            }
        }
        if (!spliced) result.addAll(textLayer)
        return result.ifEmpty { listOf(ChatMessagePart.Text(baked)) }
    }

    private fun cardOf(a: Assistant) = AssistantCardMapper.pipelineCardOf(a)

    private data class PrefixRevisionKey(
        val card: PipelineCard,
        val config: SessionConfig,
        val modelWireId: String,
        val systemPromptOverride: String,
        val profile: UserProfile,
        val preset: TavernPreset,
        val contextViewRevision: Long = 0L,
        val contributorRevisions: List<Pair<String, Any>> = emptyList(),
    )

    companion object {
        private val MACRO_NAME_SCAN = Regex("""\{\{\s*([a-zA-Z_][a-zA-Z0-9_]*)""")
    }
}

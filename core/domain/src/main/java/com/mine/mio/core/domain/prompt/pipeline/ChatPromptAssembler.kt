package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.a2ui.A2uiSplitEvent
import com.mine.mio.core.a2ui.A2uiStreamSplitter
import com.mine.mio.core.domain.automation.actionFor
import com.mine.mio.core.domain.chat.ChainWindow
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.memory.StorySceneMemory
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.model.AutomationAction
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.domain.prompt.card.AssistantCardMapper
import com.mine.mio.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.mio.core.domain.prompt.memory.MemoryPools
import com.mine.mio.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.mio.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.A2uiProtocol
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.first
import com.mine.mio.core.domain.workspace.WorkspacePrompt
import com.mine.mio.core.domain.workspace.WorkspacePromptConfig
import com.mine.mio.core.domain.workspace.WorkspaceRun
import com.mine.mio.core.domain.workspace.WorkspaceSource
import com.mine.mio.core.domain.workspace.WorkspaceSkillSource
import com.mine.mio.core.domain.harness.HarnessEventBus
import com.mine.mio.core.domain.harness.HarnessEvents
import com.mine.mio.core.domain.harness.HarnessScopeMatch
import com.mine.mio.core.domain.harness.PromptAssembleInvocation
import com.mine.mio.core.domain.prompt.macro.MacroProviderRegistry

// 组装产物：注入后的消息、工作区渲染计划和诊断。
data class AssembledPrompt(
    val messages: List<PromptMessage>,
    val workspacePrompt: WorkspacePrompt? = null,
)

// 统一提示词管线装配入口：接入开放 PromptContributor、MacroProviderRegistry 与 prompt.assemble 洋葱中间件。
class ChatPromptAssembler(
    private val presetRepo: PresetRepository? = null,
    private val worldBookRepo: WorldBookRepository? = null,
    private val regexRepo: RegexRepository? = null,
    private val settingsRepo: SettingsRepository,
    private val modelRepo: ModelRepository,
    private val memoryRepo: MemoryRepository? = null,
    private val skillRepo: SkillRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val workspaceSource: WorkspaceSource? = null,
    private val workspaceSkills: WorkspaceSkillSource? = null,
    private val automation: AutomationRepository? = null,
    private val contextViewStore: com.mine.mio.core.domain.context.ContextViewStore? = null,
    private val pipelineRegistry: TurnPipelineRegistry? = null,
    private val requirePreset: Boolean = (presetRepo != null),
    private val pipelineRegistryProvider: () -> TurnPipelineRegistry? = { pipelineRegistry },
    private val harnessEventsProvider: () -> HarnessEventBus? = { null },
    private val macroProvidersProvider: () -> MacroProviderRegistry? = { null },
    private val workspacePromptConfig: WorkspacePromptConfig = WorkspacePromptConfig(),
) {
    private val fallbackSanitizer = ProjectSkillHistoryContributor()
    suspend fun storyAction(sessionId: String, assistant: Assistant, config: SessionConfig?): AutomationTask? =
        config?.presetId?.takeIf { it.isNotBlank() }?.let { presetId ->
            automation?.actionFor(AutomationAction.STORY_SCENE, sessionId, assistant.id.orEmpty(), presetId)
        }

    suspend fun openWorkspace(sessionId: String, config: SessionConfig, temporary: Boolean = false): WorkspaceRun? =
        workspaceSource?.openForRun(sessionId, config, temporary)

    suspend fun assemble(
        assistant: Assistant,
        // 会话配置快照（#47：路线与载荷只读这份；null = 新聊天/坏 JSON 哨兵 ⇒ effectiveConfig 回退助手当前值一次）
        sessionConfig: SessionConfig?,
        // wire 名（"gpt-4o"）：直进 PipelineConfig.model 供 {{model}} 宏，非库主键
        modelWireId: String,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        // 执行会话 id：记忆六宏通过会话树找到归属，其他组装仍使用执行会话。
        sessionId: String? = null,
        // 思考回传开关（提供商级，默认开）：历史轮思考原文/签名是否随请求发回
        thinkingPassback: Boolean = true,
        // 管线级系统提示覆盖（按轮指令，流程节点 prompt 通道；空 = 无覆盖）
        systemPromptOverride: String = "",
        // 当步真实可调用工具名集（{{hasTool::*}} 门禁取值源，2026-11-14）：由调用方按当步工具表现取后传入；
        // 空集 = 门禁全关（单测/未接线调用照旧不声明）
        toolNames: Set<String> = emptySet(),
        beforeRunKnowledge: (suspend (knowledgeBaseId: String, input: String) -> String)? = null,
        workspace: WorkspaceRun? = null,
        deferWorkspace: Boolean = false,
        storyAction: AutomationTask? = null,
        requireSelectedPreset: Boolean = false,
        runId: String? = null,
        allowPresetless: Boolean = !requirePreset,
    ): AssembledPrompt {
        val (inputText, images) = ChatInputMapper.userInputOf(userInput)
        val videos = ChatInputMapper.videosOf(userInput)
        // 折叠窗口 + 无损上下文视图投影：Room 原始记录零修改，仅按 ContextViewState 投影喂给模型的窗口。
        val rawWindow = ChainWindow.promptWindow(history)
        val viewState = if (contextViewStore != null && !sessionId.isNullOrBlank()) {
            contextViewStore.get(sessionId)
        } else {
            com.mine.mio.core.domain.context.ContextViewState.EMPTY
        }
        val visibleWindow = com.mine.mio.core.domain.context.ContextViewProjector.project(rawWindow, viewState)
        val hist = buildList {
            addAll(ChatInputMapper.historyOf(visibleWindow, thinkingPassback))
            if (inputText.isNotBlank() || images.isNotEmpty() || videos.isNotEmpty()) {
                add(PipelineHistoryMessage("user", inputText, images = images, videos = videos))
            }
        }

        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig, assistant)
        val payload = presetRepo?.let { repo ->
            PromptRouteResolver.resolvePreset(
                configPresetId = cfg.presetId,
                lookup = repo::getById,
                builtin = { repo.getById(BUILTIN_PRESET_ID) },
            )
        }
        if (payload == null) {
            check(!requireSelectedPreset) { "步骤绑定的预设已删除" }
            if (!allowPresetless) {
                error("内置预设缺失（BootstrapService 未播种或被删）——提示词工程管线的地板不可用")
            }
        } else {
            check(!requireSelectedPreset || payload.source == PromptRouteResolver.PayloadSource.CONFIG) { "步骤绑定的预设已删除" }
        }

        // Regenerating an assistant message supplies the original user text in history.
        val knowledgeQuery = if (userInput.isEmpty()) hist.lastOrNull { it.role == "user" }?.content.orEmpty()
            else inputText
        val presetWorkspacePrompt = payload?.let {
            WorkspacePrompt.place(it.preset, workspace, workspaceSkills, skillRepo, workspacePromptConfig)
                ?: WorkspacePrompt.forDeferredEnvironment(it.preset, workspace, workspacePromptConfig)
        }
        val effectiveWorkspacePrompt = presetWorkspacePrompt
            ?: WorkspacePrompt.forDeferredEnvironment(run = workspace, config = workspacePromptConfig)
        val contributionContext = PromptContributionContext(
            sessionId = sessionId,
            assistant = assistant,
            config = cfg,
            modelWireId = modelWireId,
            history = visibleWindow,
            userInputText = knowledgeQuery,
            toolNames = toolNames,
            systemPromptOverride = systemPromptOverride,
            usingPreset = payload != null,
            workspace = workspace,
            hasExplicitWorkspaceEnvMacro = effectiveWorkspacePrompt?.hasExplicitEnvironmentMacro == true,
            deferredEnvironmentPlaceholder = if (deferWorkspace) effectiveWorkspacePrompt?.deferredEnvironmentPlaceholder.orEmpty() else "",
        )
        val contributors = activeContributors(sessionId, assistant.id, runId)
        val extraMacros = macroProvidersProvider()?.resolveAll(contributionContext, sessionId, assistant.id, runId).orEmpty()
        val invocation = PromptAssembleInvocation(
            context = contributionContext,
            runId = runId,
            systemPromptOverride = systemPromptOverride,
            extraMacros = extraMacros,
        )
        val terminal: suspend (PromptAssembleInvocation) -> AssembledPrompt = { active ->
            if (payload == null) {
                PromptContributionRunner.assemblePresetless(
                    assistant = assistant, cfg = cfg, hist = hist, knowledgeQuery = knowledgeQuery,
                    beforeRunKnowledge = beforeRunKnowledge, context = active.context, contributors = contributors,
                    workspacePrompt = effectiveWorkspacePrompt, deferWorkspace = deferWorkspace,
                )
            } else {
                val profile = settingsRepo.userProfile.first()
                val memoryPools = memoryRepo?.let {
                    val builder = MemoryPoolBuilder(it)
                    if (sessionRepo != null && !sessionId.isNullOrBlank()) builder.buildForSession(sessionRepo, sessionId)
                    else builder.build(sessionId, assistant.id)
                } ?: MemoryPools.EMPTY
                val skillCatalog = skillRepo?.let { SkillCatalogBuilder.build(it) }.orEmpty()
                val config = configOf(
                    modelWireId, profile, memoryPools, skillCatalog,
                    active.systemPromptOverride, toolNames, active.extraMacros,
                )
                val preset = payload.preset
                val workspacePrompt = effectiveWorkspacePrompt
                val storyMacro = PresetTextSlot.place(workspacePrompt?.preset ?: preset, "story_memory")
                val placedPreset = storyMacro?.preset ?: workspacePrompt?.preset ?: preset
                val knowledgeMacro = if (beforeRunKnowledge != null && cfg.knowledgeBaseId.isNotBlank() && knowledgeQuery.isNotBlank()) {
                    PresetTextSlot.place(placedPreset, "knowledge_retrieval")
                } else null
                val books = if (cfg.worldBookEnabled && worldBookRepo != null) {
                    worldBookRepo.getByIds(cfg.worldBookGroupIds.distinct())
                        .filter { it.ownerAssistantId == null || it.ownerAssistantId == assistant.id }
                } else emptyList()
                val (characterBooks, globalBooks) = books.partition { it.ownerAssistantId != null }
                val regexScripts = if (cfg.regexEnabled && regexRepo != null) {
                    regexRepo.getByGroups(cfg.regexGroupIds, assistant.id) + regexRepo.getByPreset(preset.id)
                } else emptyList()
                val result = PromptBuilder.build(
                    card = cardOf(assistant), preset = knowledgeMacro?.preset ?: placedPreset,
                    characterBooks = characterBooks, globalBooks = globalBooks,
                    regexScripts = regexScripts, history = hist, config = config,
                )
                val messages = if (knowledgeMacro != null && beforeRunKnowledge != null) {
                    knowledgeMacro.expand(result.messages) { beforeRunKnowledge(cfg.knowledgeBaseId, knowledgeQuery) }
                } else result.messages
                val withStory = storyMacro?.expand(messages) {
                    if (storyAction == null) "" else StorySceneMemory.context(history, knowledgeQuery)
                } ?: messages
                val mapped = PromptContributionRunner.apply(
                    base = ChatInputMapper.toPromptMessages(withStory),
                    context = active.context,
                    contributors = contributors,
                )
                AssembledPrompt(
                    messages = if (deferWorkspace) mapped else workspacePrompt?.render(mapped, toolNames) ?: mapped,
                    workspacePrompt = workspacePrompt.takeIf { deferWorkspace },
                )
            }
        }
        val events = harnessEventsProvider()
        return if (events != null) {
            events.waterfall(HarnessEvents.PROMPT_ASSEMBLE, invocation, HarnessScopeMatch(sessionId, assistant.id, runId), terminal)
        } else {
            terminal(invocation)
        }
    }

    private fun activeContributors(
        sessionId: String?,
        assistantId: String?,
        runId: String?,
    ): List<PromptContributor> {
        val registry = pipelineRegistryProvider() ?: return listOf(fallbackSanitizer)
        return registry.promptContributors(sessionId, assistantId, runId)
    }

    // 单回合 KV 静态前缀锁定的轻量配置指纹：只看会影响前缀结构的配置与资产真值
    // （角色卡 / 会话配置 / 模型 / 系统覆盖 / 用户档案 / 生效预设 / 启用世界书 / 启用正则），
    // 刻意排除墙钟时间宏、当步揭示工具集与实时记忆池，确保同回合内未改配置时不重拼前缀。
    suspend fun prefixRevision(
        assistant: Assistant,
        sessionConfig: SessionConfig?,
        modelWireId: String,
        systemPromptOverride: String = "",
        sessionId: String? = null,
        runId: String? = null,
    ): Any {
        val profile = settingsRepo.userProfile.first()
        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig, assistant)
        val preset = presetRepo?.let { repo ->
            PromptRouteResolver.resolvePreset(
                configPresetId = cfg.presetId,
                lookup = repo::getById,
                builtin = { repo.getById(BUILTIN_PRESET_ID) },
            )?.preset
        }
        val books = if (cfg.worldBookEnabled && worldBookRepo != null) {
            worldBookRepo.getByIds(cfg.worldBookGroupIds.distinct())
                .filter { it.ownerAssistantId == null || it.ownerAssistantId == assistant.id }
        } else emptyList()
        val regexScripts = if (cfg.regexEnabled && preset != null && regexRepo != null) {
            regexRepo.getByGroups(cfg.regexGroupIds, assistant.id) + regexRepo.getByPreset(preset.id)
        } else emptyList()
        val viewRev = if (contextViewStore != null && !sessionId.isNullOrBlank()) {
            contextViewStore.get(sessionId).revision
        } else 0L
        val contributorRevs = activeContributors(sessionId, assistant.id, runId).mapNotNull { contributor ->
            contributor.prefixRevision(sessionId, assistant, cfg, modelWireId)?.let { contributor.id to it }
        }
        return PrefixRevisionKey(
            card = cardOf(assistant),
            config = cfg,
            modelWireId = modelWireId,
            systemPromptOverride = systemPromptOverride,
            profile = profile,
            preset = preset,
            worldBooks = books,
            regexScripts = regexScripts,
            contextViewRevision = viewRev,
            contributorRevisions = contributorRevs,
        )
    }

    private fun configOf(
        modelWireId: String,
        profile: UserProfile,
        memoryPools: MemoryPools = MemoryPools.EMPTY,
        skillCatalog: String = "",
        systemPromptOverride: String = "",
        toolNames: Set<String> = emptySet(),
        extraMacros: Map<String, String> = emptyMap(),
    ) = PipelineConfig(
        cardRequire = listOf("name"),
        regexExecute = true,
        regexPlacements = listOf(RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.WORLD_INFO),
        model = modelWireId,
        userName = profile.name,
        persona = profile.persona,
        memoryPools = memoryPools,
        skillCatalog = skillCatalog,
        systemPromptOverride = systemPromptOverride,
        toolNames = toolNames,
        extraMacros = extraMacros,
    )

    // 编辑落库通道（ST messageEditCompleted 的 Mio 形态）：宏落库烘焙（幂等）、正则不落库（消费端补跑默认档）。
    // 宏上下文与显示端同构（char/user/persona/model/chatId/历史全量时间线）；返回新 parts，空 parts 兜底单 Text。
    // M2.3：编辑文本含 <a2ui-json> 块 → 经 A2uiStreamSplitter 重切成 Text + A2ui parts（卡还是卡，不退化
    // 纯文本）；文本层（Text+A2ui）整体替换、在首个文本层位置拼接，思考/工具/附件原样保留——同时杀旧雷：
    // 旧实现把每个 Text part 都替换成全文，A2UI 卡把散文切成两段 Text，编辑一次 = 散文重复两份。
    suspend fun applyEditReceipt(
        assistant: Assistant?,
        modelId: String,
        sessionId: String,
        history: List<ChatMessage>,
        parts: List<ChatMessagePart>,
        newText: String,
    ): List<ChatMessagePart> {
        val profile = settingsRepo.userProfile.first()
        val resolvedModelId = modelId.ifBlank { assistant?.modelId.orEmpty() }
        val resolved = modelRepo.getById(resolvedModelId)
        // 显示名（唯一口径 ModelInfo.displayName）→ 模型已删回退裸 id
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
        val textLayer = splitTextLayer(baked)
        val result = mutableListOf<ChatMessagePart>()
        var spliced = false
        for (part in parts) {
            val isTextLayer = part is ChatMessagePart.Text || part is ChatMessagePart.A2ui
            if (isTextLayer) {
                if (!spliced) {
                    result.addAll(textLayer)
                    spliced = true
                }
            } else if (!StorySceneMemory.isSubmission(part)) {
                result.add(part)
            }
        }
        if (!spliced) result.addAll(textLayer)
        return result.ifEmpty { listOf(ChatMessagePart.Text(baked)) }
    }

    // 编辑文本 → 文本层 parts（Text + A2ui）：与生成期同一把分裂器、同一套事件语义（BlockOpened 起
    // raw 含开标签、BlockAppended 增长、闭标签随最后一次追加），散文段间合并为单 Text。
    private fun splitTextLayer(text: String): List<ChatMessagePart> {
        val splitter = A2uiStreamSplitter()
        val out = mutableListOf<ChatMessagePart>()
        val prose = StringBuilder()
        fun flushProse() {
            if (prose.isNotEmpty()) {
                out.add(ChatMessagePart.Text(prose.toString()))
                prose.clear()
            }
        }
        val events = splitter.feed(text) + splitter.close()
        for (event in events) {
            when (event) {
                is A2uiSplitEvent.Prose -> prose.append(event.text)
                A2uiSplitEvent.BlockOpened -> {
                    flushProse()
                    out.add(ChatMessagePart.A2ui(A2uiProtocol.OPEN_TAG))
                }
                is A2uiSplitEvent.BlockAppended -> {
                    val last = out.lastOrNull() as? ChatMessagePart.A2ui ?: continue
                    out[out.lastIndex] = last.copy(raw = last.raw + event.text)
                }
                A2uiSplitEvent.BlockClosed -> Unit
            }
        }
        flushProse()
        return out
    }

    // 助手 → 角色卡管线视图（PromptBuilder 的 card 段；系统指令已随卡字段退役，常驻系统提示由预设承载）
    private fun cardOf(a: Assistant) = AssistantCardMapper.pipelineCardOf(a)

    private data class PrefixRevisionKey(
        val card: PipelineCard,
        val config: SessionConfig,
        val modelWireId: String,
        val systemPromptOverride: String,
        val profile: UserProfile,
        val preset: com.mine.mio.core.model.TavernPreset?,
        val worldBooks: List<com.mine.mio.core.model.WorldBook>,
        val regexScripts: List<com.mine.mio.core.model.RegexScript>,
        val contextViewRevision: Long = 0L,
        val contributorRevisions: List<Pair<String, Any>> = emptyList(),
    )
}

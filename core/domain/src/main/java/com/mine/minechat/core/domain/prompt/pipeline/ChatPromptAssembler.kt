package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.a2ui.A2uiSplitEvent
import com.mine.minechat.core.a2ui.A2uiStreamSplitter
import com.mine.minechat.core.domain.automation.actionFor
import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.domain.prompt.memory.StorySceneMemory
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.prompt.skill.SkillCatalogBuilder
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SkillRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.A2uiProtocol
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.first
import com.mine.minechat.core.domain.workspace.WorkspacePrompt
import com.mine.minechat.core.domain.workspace.WorkspaceRun
import com.mine.minechat.core.domain.workspace.WorkspaceSource
import com.mine.minechat.core.domain.workspace.WorkspaceSkillSource
import com.mine.minechat.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX

// 组装产物：请求消息序列（图片已挂载）+ 管线采样参数（VM 侧与助手手动值合并）
data class AssembledPrompt(
    val messages: List<PromptMessage>,
    val sampling: SamplingParams,
    val workspacePrompt: WorkspacePrompt? = null,
)

// 提示词工程组装管线的聊天接线面：把 助手/预设/世界书/正则 四路库数据解析成 PromptBuilder 入参并组装，供生成链与 VM 消费；编辑落库走 [applyEditReceipt]。
// 单组装路线（#73 提示词工程统一）：载荷两层（快照绑定 → 内置兜底）；历史只送折叠窗口段，图片挂末条 user 消息。
class ChatPromptAssembler(
    private val presetRepo: PresetRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
    private val settingsRepo: SettingsRepository,
    private val modelRepo: ModelRepository,
    // 记忆注入池来源（{{memory_*}}/{{profile_*}} 六宏）；null = 不注入（记忆功能未装配/单测）
    private val memoryRepo: MemoryRepository? = null,
    // 技能目录池来源（{{skill}} 宏，#72 M6 L1）；null = 不注入（技能功能未装配/单测）
    private val skillRepo: SkillRepository? = null,
    private val sessionRepo: SessionRepository? = null,
    private val workspaceSource: WorkspaceSource? = null,
    private val workspaceSkills: WorkspaceSkillSource? = null,
    private val automation: AutomationRepository? = null,
) {
    suspend fun storyAction(sessionId: String, assistant: Assistant, config: SessionConfig?): AutomationTask? =
        config?.presetId?.takeIf { it.isNotBlank() }?.let { presetId ->
            automation?.actionFor(AutomationAction.STORY_SCENE, sessionId, assistant.id.orEmpty(), presetId)
        }

    suspend fun openWorkspace(sessionId: String, config: SessionConfig): WorkspaceRun? =
        workspaceSource?.open(sessionId, config)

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
    ): AssembledPrompt {
        val (inputText, images) = ChatInputMapper.userInputOf(userInput)
        // 折叠窗口（阶段 4）：历史只送 ChainWindow.promptWindow 段（压缩后 = 最新摘要行起），老行不删、只是不进 prompt
        val hist = buildList {
            addAll(ChatInputMapper.historyOf(ChainWindow.promptWindow(history), thinkingPassback))
            if (inputText.isNotBlank()) {
                add(PipelineHistoryMessage("user", inputText, videos = ChatInputMapper.videosOf(userInput)))
            }
        }

        // 宏接线：{{user}}/{{persona}} ← 用户档案（组装时读当前值）
        val profile = settingsRepo.userProfile.first()
        // 记忆六宏取值源：suspend 侧查库算好（宏引擎是同步纯函数，不能自己查库）
        val memoryPools = memoryRepo?.let {
            val builder = MemoryPoolBuilder(it)
            if (sessionRepo != null && !sessionId.isNullOrBlank()) {
                builder.buildForSession(sessionRepo, sessionId)
            } else {
                builder.build(sessionId, assistant.id)
            }
        } ?: MemoryPools.EMPTY
        // 技能目录宏（{{skill}}）取值源：同款 suspend 侧预取——只承载描述，正文由 skill 工具按需加载
        val skillCatalog = skillRepo?.let { SkillCatalogBuilder.build(it) }.orEmpty()
        val config = configOf(modelWireId, profile, memoryPools, skillCatalog, systemPromptOverride, toolNames)

        // 单组装路线（提示词工程统一）：载荷两层（快照绑定 → 内置兜底）；系统提示由预设条目承载（2026-11-11）
        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig, assistant)
        val payload = PromptRouteResolver.resolvePreset(
            configPresetId = cfg.presetId,
            lookup = presetRepo::getById,
            builtin = { presetRepo.getById(BUILTIN_PRESET_ID) },
        ) ?: error("内置预设缺失（BootstrapService 未播种或被删）——提示词工程管线的地板不可用")
        val preset = payload.preset
        val workspacePrompt = WorkspacePrompt.place(preset, workspace, workspaceSkills, skillRepo)
        // Regenerating an assistant message supplies the original user text in history.
        val knowledgeQuery = if (userInput.isEmpty()) hist.lastOrNull { it.role == "user" }?.content.orEmpty()
            else inputText
        val storyMacro = PresetTextSlot.place(workspacePrompt?.preset ?: preset, "story_memory")
        val placedPreset = storyMacro?.preset ?: workspacePrompt?.preset ?: preset
        val knowledgeMacro = if (beforeRunKnowledge != null && cfg.knowledgeBaseId.isNotBlank() && knowledgeQuery.isNotBlank()) {
            PresetTextSlot.place(placedPreset, "knowledge_retrieval")
        } else null
        // 零引用：世界书/正则开关与引用全读会话快照 cfg；私有书按 owner id 查（死引用读时过滤）
        val characterBooks = if (cfg.worldBookEnabled) {
            worldBookRepo.getPrivateForAssistant(assistant.id)
        } else {
            emptyList()
        }
        val globalBooks = worldBookRepo.getByIds(cfg.referencedWorldBookIds)

        val regexScripts = buildList {
            if (cfg.regexEnabled) addAll(regexRepo.getPrivateForAssistant(assistant.id))
            addAll(regexRepo.getByPreset(preset.id))
            addAll(regexRepo.getByIds(cfg.referencedRegexScriptIds))
        }

        val result = PromptBuilder.build(
            card = cardOf(assistant),
            preset = knowledgeMacro?.preset ?: placedPreset,
            characterBooks = characterBooks,
            globalBooks = globalBooks,
            regexScripts = regexScripts,
            history = hist,
            config = config,
        )
        val messages = if (knowledgeMacro != null && beforeRunKnowledge != null) {
            knowledgeMacro.expand(result.messages) { beforeRunKnowledge(cfg.knowledgeBaseId, knowledgeQuery) }
        } else result.messages
        val withStory = storyMacro?.expand(messages) {
            if (storyAction == null) "" else listOf(storyAction.prompt, StorySceneMemory.context(history, knowledgeQuery))
                .filter { it.isNotBlank() }.joinToString("\n\n")
        } ?: messages
        val mapped = ChatInputMapper.toPromptMessages(withStory, images).map { message ->
            if (message.toolName == "skill" && message.texts.any { it.startsWith(PROJECT_SKILL_RESULT_PREFIX) }) {
                message.copy(texts = listOf("项目 Skill 正文只用于激活它的运行。"))
            } else message
        }
        return AssembledPrompt(
            messages = if (deferWorkspace) mapped else workspacePrompt?.render(mapped, toolNames) ?: mapped,
            sampling = result.sampling,
            workspacePrompt = workspacePrompt.takeIf { deferWorkspace },
        )
    }

    // 两路共用的管线配置（路线差异只在入参面：简单路线不传预设/书/脚本）
    private fun configOf(
        modelWireId: String,
        profile: UserProfile,
        memoryPools: MemoryPools = MemoryPools.EMPTY,
        skillCatalog: String = "",
        systemPromptOverride: String = "",
        toolNames: Set<String> = emptySet(),
    ) = PipelineConfig(
        // 客户端容忍：无开场白的助手是常态，只强制角色名
        cardRequire = listOf("name"),
        // App 语义：登记的脚本即执行（配置.py 的 execute=False 是请求对照实验态）
        regexExecute = true,
        // ST 语义：聊天双位 + 世界书全开（用户输入/AI输出/世界书条目；
        // 按消息类型路由见 core:domain PipelineRegexRouting）
        regexPlacements = listOf(
            RegexPlacement.USER_INPUT, RegexPlacement.AI_OUTPUT, RegexPlacement.WORLD_INFO),
        model = modelWireId,
        userName = profile.name,
        persona = profile.persona,
        // 记忆注入六宏 + 技能目录宏取值源（本函数调用方在 suspend 侧查库算好后传入）
        memoryPools = memoryPools,
        skillCatalog = skillCatalog,
        // 按轮系统提示覆盖（流程节点 prompt；空 = 无覆盖）
        systemPromptOverride = systemPromptOverride,
        // {{hasTool::*}} 门禁取值源（当步真实工具表；空集 = 门禁全关）
        toolNames = toolNames,
    )

    // 编辑落库通道（ST messageEditCompleted 的 MineChat 形态）：宏落库烘焙（幂等）、正则不落库（消费端补跑默认档）。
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
}

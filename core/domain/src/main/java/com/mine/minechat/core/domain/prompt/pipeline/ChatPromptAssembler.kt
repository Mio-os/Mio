package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.chat.ChainWindow
import com.mine.minechat.core.domain.prompt.card.AssistantCardMapper
import com.mine.minechat.core.domain.prompt.memory.MemoryPoolBuilder
import com.mine.minechat.core.domain.prompt.memory.MemoryPools
import com.mine.minechat.core.domain.prompt.regex.DisplayMacroEvaluator
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.ChatMessage
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.PromptMessage
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.first

/** 组装产物：请求消息序列（图片已挂载）+ 管线采样参数（VM 侧与助手手动值合并）。 */
data class AssembledPrompt(
    val messages: List<PromptMessage>,
    val sampling: SamplingParams,
)

/**
 * ST 组装管线的聊天接线面（方案.md §7 阶段 F）：把 助手/预设/世界书/正则 四路库数据
 * 解析成 [PromptBuilder.build] 的入参并组装（依赖纯 domain：仓库接口 + 管线 + core:model；
 * Koin 装配住 feature:chat ChatModule，生成链与 VM 只消费 [assemble] 的产物）；
 * 编辑落库通道见 [applyEditReceipt]。
 *
 * 解析规则（对照 st_pipeline 收集层语义）：
 *  - **路线分叉 = 注入模式唯一权威**（铁律 → st-boundary.md §1 第 5 条；**#47 快照制**：路线与载荷
 *    只读**会话 config 快照**——建行即定型、助手后改不回溯、生成零引用链）：生效配置经
 *    [PromptRouteResolver.effectiveConfig]（config 缺 = 新聊天/坏 JSON 哨兵 ⇒ 助手当前值回退一次）。
 *    `SIMPLE` → 简单路线（[PromptBuilder.buildSimple]：助手级「系统提示」+ 历史，**零注入，绑定不消费**）；
 *    `PRESET` → 预设路线（载荷经 [PromptRouteResolver.resolvePreset] 两层：快照绑定 → 内置默认预设
 *    `BUILTIN_PRESET_ID`；内置缺失 = 工程事故 ⇒ 空注入 = 与 SIMPLE 同构产出）。**路线永不从绑定推导**；
 *    世界书/正则开关与引用同读快照。
 *  - 世界书（仅预设路线）：助手私有书（受 [SessionConfig.worldBookEnabled] 会话快照总开关门控）= character 桶；
 *    引用的全局书 = global 桶（各自 enabled 决定生效）；
 *  - 正则三级按组装序拼接（仅预设路线）：助手私有（受 [SessionConfig.regexEnabled] 会话快照门控）→ 预设内置 →
 *    引用的全局（对照 regex_engine.collect 的 card → preset → global）；
 *  - 卡映射：[Assistant.mainPromptOverride] 是卡 main prompt 的**预设覆盖位**——预设路线
 *    保留 `mainPromptOverride.ifBlank { systemPrompt }` 的既有合并（覆盖预设 main 槽）；
 *    **简单路线无预设可覆盖 ⇒ 该列整条落空**，`systemPrompt` 只取助手级「系统提示」
 *    （[Assistant.systemPrompt]，助手详情 → 提示工程 → 系统提示）。firstMessage → first_mes、
 *    mesExamples → mes_example 两路同构；
 *  - 本轮用户输入：文本作为末条 user 历史行进管线（可被宏/正则改写，{{input}} 取它）；
 *    图片不进管线，组装完挂到产物最后一条 user 消息上（无则补挂纯图片消息）；
 *  - **折叠窗口（阶段 4）**：历史只送 [ChainWindow.promptWindow] 那一段（压缩后 = 最新摘要行起，
 *    摘要以 assistant 历史行身份进 prompt；未压缩 = 全链原样）。老行仍完整在树里与页面上，只是不进 prompt；
 *    ⚠ world info `AT_DEPTH` 的深度基准随之变浅 —— 压缩是**宣告式**的产品决策（见 `ChainWindow` KDoc）；
 *  - 宏接线（两路皆跑）：{{user}}/{{persona}} ← SettingsRepository.userProfile（用户名/用户设定，
 *    组装时读当前值；预设路线下设定另经预设 persona_format 包装进 personaDescription 槽，空则跳槽）。
 */
class ChatPromptAssembler(
    private val presetRepo: PresetRepository,
    private val worldBookRepo: WorldBookRepository,
    private val regexRepo: RegexRepository,
    private val settingsRepo: SettingsRepository,
    private val modelRepo: ModelRepository,
    /** 记忆注入池来源（`{{memory_*}}`/`{{profile_*}}` 六宏）。null = 不注入（记忆功能未装配/单测）。 */
    private val memoryRepo: MemoryRepository? = null,
) {

    suspend fun assemble(
        assistant: Assistant,
        /** 会话配置快照（#47：生成零引用——路线与载荷只读这份；null = 新聊天/坏 JSON 哨兵 ⇒ effectiveConfig 回退助手当前值一次）。 */
        sessionConfig: SessionConfig?,
        /** wire 名（"gpt-4o"）：直进 PipelineConfig.model 供 {{model}} 宏，非库主键。 */
        modelWireId: String,
        history: List<ChatMessage>,
        userInput: List<ChatMessagePart>,
        /** 当前会话 id（记忆六宏的会话级池锚点；空/null = 会话级池恒空）。 */
        sessionId: String? = null,
    ): AssembledPrompt {
        val (inputText, images) = ChatInputMapper.userInputOf(userInput)
        // ⭐ 折叠窗口（阶段 4）：只送 ChainWindow.promptWindow 那一段（压缩后 = 最新摘要行起，
        // assistant 历史行身份进 prompt），未压缩 = 全链原样（零行为变化）。老行一条不删，只是不再进 prompt。
        val hist = buildList {
            addAll(ChatInputMapper.historyOf(ChainWindow.promptWindow(history)))
            if (inputText.isNotBlank()) add(PipelineHistoryMessage("user", inputText))
        }

        // 宏接线：{{user}}/{{persona}} ← 用户档案（组装时读当前值，DataStore 保证 name 非空回落「Mine」）
        val profile = settingsRepo.userProfile.first()
        // 记忆六宏取值源：suspend 侧查库算好（宏引擎是同步纯函数，不能自己查库）
        val memoryPools = memoryRepo
            ?.let { MemoryPoolBuilder(it).build(sessionId, assistant.id) }
            ?: MemoryPools.EMPTY
        val config = configOf(modelWireId, profile, memoryPools)

        // ⭐ 路线 = 注入模式唯一权威（[PromptRouteResolver]，禁止直读 presetId 判路线）：
        // #47 快照制——生成零引用，路线与载荷只读会话 config（建行即定型）；SIMPLE → 零注入
        // 绑定不消费；PRESET → 载荷两层（config.presetId → 内置兜底），内置缺失（工程事故）
        // ⇒ 空注入 = 与 SIMPLE 同构产出。
        val cfg = PromptRouteResolver.effectiveConfig(sessionConfig, assistant)
        val payload = if (PromptRouteResolver.modeOf(cfg) == PromptMode.PRESET) {
            PromptRouteResolver.resolvePreset(
                configPresetId = cfg.presetId,
                lookup = presetRepo::getById,
                builtin = { presetRepo.getById(BUILTIN_PRESET_ID) },
            )
        } else {
            null
        }
        val result = if (payload == null) {
            PromptBuilder.buildSimple(
                card = cardOf(assistant, simpleRoute = true),
                history = hist,
                config = config,
            )
        } else {
            val preset = payload.preset
            // #47 零引用：世界书/正则的开关与引用全读会话快照 cfg（建行定型），不回溯助手行——
            // 私有书按 owner id 查（死引用读时过滤，助手删除则会话已级联删）。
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

            PromptBuilder.build(
                card = cardOf(assistant, simpleRoute = false),
                preset = preset,
                characterBooks = characterBooks,
                globalBooks = globalBooks,
                regexScripts = regexScripts,
                history = hist,
                config = config,
            )
        }
        return AssembledPrompt(
            messages = ChatInputMapper.toPromptMessages(result.messages, images),
            sampling = result.sampling,
        )
    }

    /** 两路共用的管线配置（路线差异只在入参面：简单路线不传预设/书/脚本，见 [assemble]）。 */
    private fun configOf(
        modelWireId: String,
        profile: UserProfile,
        memoryPools: MemoryPools = MemoryPools.EMPTY,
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
        // 记忆注入六宏取值源（本函数调用方在 suspend 侧查库算好后传入）
        memoryPools = memoryPools,
    )

    /**
     * 编辑落库通道（ST script.js:8090-8133 messageEditCompleted 的 MineChat 形态；
     * 裁决与偏差清单见 design/功能/编辑落库通道/方案.md）：
     *  - 正则**不落库**：方案 B「库里永远存原文」+ 显示/prompt 消费端会补跑默认档——
     *    若照 ST :8100 在编辑期烘焙正则 receipt，非幂等脚本将被二次变换。ST 渲染期
     *    （isMarkdown=true，script.js:1809-1813）永不重跑默认档，其 receipt 只持久化一次，
     *    本 App 无该前提；
     *  - 宏**落库**（决策 A，ST :8115 `text = substituteParams(text)`）：宏折叠幂等
     *    （烘焙后无 {{ 残留，prompt 期 :3886 重求值 = no-op，ST 对已烘焙存储文重求值同构）；
     *  - 文档化跳过：trim_spaces(:8110) / bias(:8114-8118) / characterOverride(:8104) /
     *    narrator SLASH 位(:8093)——本 App 无对应机制。
     *
     * 宏上下文与显示端同构（ChatScreen macroEvaluator.update 同参）：char=助手名、
     * user/persona=用户档案、model=显示名（无名回退 wire 名 ≡ ChatScreen currentModel 解析）、
     * chatId=会话、聊天历史=[history] 全量时间线（{{lastMessage}} 系数据源；ST 编辑期
     * chat 数组同样仍含被编辑消息的旧文——:8119 在 :8115 之后才赋值）。
     * 返回新 parts：Text 全部替换为烘焙文（编辑只动正文，附件/思考/工具块原样保留），
     * 空 parts 兜底单 Text（与 VM 旧行为一致）。
     */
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
        return parts.map { part ->
            if (part is ChatMessagePart.Text) part.copy(content = baked) else part
        }.ifEmpty { listOf(ChatMessagePart.Text(baked)) }
    }

    /**
     * 助手 → 角色卡管线视图（映射方向对照 AssistantViewModel 的卡导入）。
     *
     * [simpleRoute] 只分叉 `system_prompt` 一路：预设路线 = `mainPromptOverride.ifBlank { systemPrompt }`
     * （卡 main prompt 作预设 main 槽覆盖位）；简单路线 = **只取助手级「系统提示」**
     * （[Assistant.systemPrompt]；`mainPromptOverride` 是「覆盖预设」的位，无预设可覆盖 ⇒ 整条落空）。
     * 其余字段两路同构（都不作为消息注入，只在宏上下文/CF 中可见）。
     */
    private fun cardOf(a: Assistant, simpleRoute: Boolean) = AssistantCardMapper.pipelineCardOf(a, simpleRoute)
}

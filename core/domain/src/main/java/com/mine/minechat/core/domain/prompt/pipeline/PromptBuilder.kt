package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.domain.prompt.preset.PresetExpander
import com.mine.minechat.core.domain.prompt.regex.RegexEngine
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookCollector
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookLayout
import com.mine.minechat.core.model.PresetModelParams
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook

/**
 * ST 组装管线主编排 —— 对照权威参照 `st_pipeline/assembler.py` build() 逐步复刻
 * （方案.md §4.2 十三步 / §7 阶段 F）：
 *
 *  1 卡校验 → 2 字段覆盖 → 3 宏上下文 → 4 卡字段过宏(CF) → 5 聊天历史(wrap/开场白回落/last_user)
 *  → 6 世界书子链([PipelineWorldInfo]) → 7 预设展开(SLOT + [PresetExpander]；无预设回退裸卡字段)
 *  → 8 扩展提示词 → 9 聊天消息正则(ST 路由·[PipelineRegexRouting]) → 10 最终宏(input/feedChat/apply)
 *  → 11 丢空 → 12 squash → 13 采样 + 未替换宏。
 *
 * 另有 [buildSimple]：**未绑定预设**时应用原生的简单路线（系统提示 + 历史，零注入），
 * 不属于上述十三步、也不属 ST 对拍面（ST 恒有预设，无此态）——详见该函数 KDoc。
 *
 * 文档化偏差（PromptBuilderBehaviorTest / PipelineRegexRoutingTest 锁定）：
 *  1. 卡校验单源：Python 查 data.{k} 与 顶层.{k} 双份并报两个坏项，MineChat 卡单源
 *     → 空字段清单只报字段名；消息前缀 [ERR_CARD_INVALID] 逐字一致；
 *  2. 方案 §4.2 步骤 5「历史 early 正则」在权威 Python 中不存在——正则只在世界书条目
 *     （位置 5）与步骤 9 聊天消息（ST 路由）两处跑；
 *  3. squash 合并分隔符恒 '\n'：Python sep=REQ.squash_separator 算而不用（死代码）；
 *  4. Python squash 就地改写共享 dict（返回的 pre-squash msgs 同被污染）；Kotlin 同样
 *     就地改写 [PipelineMessage]，但对外只暴露 squash 后消息，无污染面；
 *  5. 步骤 9 正则按 **ST 语义路由**（真实抓包 st_req.txt 逐字节实证；Python `for m in msgs`
 *     全消息无差别是参照失真，此处以 ST 为准，见 [PipelineRegexRouting]）：只跑 `chatHistory·`
 *     槽位——user 行只吃 USER_INPUT(1)、assistant 行只吃 AI_OUTPUT(2)；深度从最新 = 1
 *     （min/maxDepth 闭区间）；纯显示皮肤（markdownOnly && !promptOnly）跳过；预设系统块、
 *     扩展提示词、WIDepth、prefill 零聊天正则。
 */
object PromptBuilder {

    /** 卡校验失败消息前缀（Python ValueError 文案逐字一致，后接逗号分隔空字段清单）。 */
    const val ERR_CARD_INVALID = "角色卡校验失败，不可挂载。空字段: "

    /** 扩展提示词键（assembler EXT_KEYS；注入顺序 = 列表顺序，slot = 键名）。 */
    val EXT_KEYS = listOf(
        "1_memory", "2_floating_prompt", "3_vectors", "4_vectors_data_bank", "chromadb")

    /** squash 排除槽位（openai.js squashSystemMessages 的 excludeList）。 */
    private val SQUASH_EXCLUDE = setOf("newMainChat", "newChat", "groupNudge")

    private val regexEngine = RegexEngine()

    /**
     * 全链组装。[characterBooks] = 卡内嵌 + 助手私有书（调用方按总开关门控传空），
     * [globalBooks] = 助手引用的全局书；[regexScripts] = 三级正则按组装序传入
     * （私有 → 预设内置 → 全局引用，对照 regex_engine.collect：card → preset → global；
     * 卡内嵌正则属阶段 G）。[preset]=null 或 [PipelineConfig.presetEnabled]=false 走裸卡回退。
     */
    fun build(
        card: PipelineCard,
        preset: TavernPreset?,
        characterBooks: List<WorldBook> = emptyList(),
        globalBooks: List<WorldBook> = emptyList(),
        regexScripts: List<RegexScript> = emptyList(),
        history: List<PipelineHistoryMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ): PipelineResult {
        // ── 1-2. 卡校验 + 字段覆盖 ──
        var d = card
        val bad = config.cardRequire.filter { (d.field(it) ?: "").isBlank() }
        if (bad.isNotEmpty()) {
            throw IllegalArgumentException(ERR_CARD_INVALID + bad.joinToString(", "))
        }
        for ((k, v) in config.cardOverride) if (v.isNotEmpty()) d = d.withField(k, v)

        // ── 3-4. 宏上下文 + 卡字段过宏（与 [buildSimple] 共用同源实现，避免两条路宏接线漂移）──
        val ctx = macroContextOf(d, config)
        val eng = TavernMacroResolver(ctx)
        val cf = cfOf(d, eng)

        // ── 5. 聊天历史（先于世界书：激活扫描拿历史原文当扫描文本）──
        val hist = buildHist(history, cf.getValue("first_mes"), config.historyWrap)
        val lastUser = hist.lastOrNull { it.role == ROLE_USER }?.raw ?: ""
        // 预喂聊天历史：步骤 6/9 正则的 macroEval 钩子（ST :444/:460 substituteParams）需见
        // 聊天状态宏（{{lastMessage}} 系——ST 端 getRegexedString 期聊天上下文全量在位）；
        // 步骤 10 会按 last_user 替换规则重喂覆盖。素材零宏命中已扫描实证 → golden 中性
        eng.feedChat(hist.map { MacroChatMessage(it.role, it.raw) })

        // ── 6. 世界书子链（收集 → 合并 → 宏/正则 → 激活 → 分桶 → 输出口）──
        val wi = PipelineWorldInfo.run(
            WorldBookCollector.collect(characterBooks, globalBooks),
            config, eng, regexScripts, hist.joinToString("\n") { it.raw })

        // ── 7. 预设展开（SLOT 构造 + 阶段 E 展开器；无预设 → 裸卡字段回退）──
        var msgs: List<PipelineMessage>
        val trace: List<PresetExpander.PresetTrace>
        if (preset != null && config.presetEnabled) {
            val r = PresetExpander.expand(
                entries = preset.entries.filter { it.mounted }.sortedBy { it.entryIndex },
                slots = buildSlots(preset, cf, wi, config.persona),
                history = hist.map { PresetExpander.ChatHistoryLine(it.role, it.content, it.segments) },
                depthGroups = wi.depthGroups,
                onlyEnabled = config.presetOnlyEnabled,
            )
            msgs = r.msgs.map { PipelineMessage(it.role, it.content, it.slot, it.segments) }
            trace = r.trace
        } else {
            msgs = buildList {
                add(PipelineMessage(ROLE_SYSTEM, cf.getValue("description"), "charDescription"))
                hist.forEach {
                    add(PipelineMessage(it.role, it.content, "chatHistory·${it.role}", it.segments))
                }
            }
            trace = emptyList()
        }

        // ── 8. 扩展提示词（值 strip 非空才注入 system，内容过宏）──
        for (k in EXT_KEYS) {
            val v = config.extensionPrompts[k]
            if (!v.isNullOrBlank()) msgs += PipelineMessage(ROLE_SYSTEM, eng.apply(v) ?: v, k)
        }

        // ── 9. 聊天消息正则（ST 路由：只跑 chatHistory· 槽；类型选脚本、深度从最新 = 1；
        //        系统块/扩展/WIDepth 零聊天正则——对照真实抓包 st_req.txt，偏差 5）──
        // ⚠ **结构化历史行整体跳过**（2026-10-28）：它们带 tool_use/tool_result 配对与思考签名，
        // 改写正文 = 配对失配（400）或签名失效。原生请求一律不动是硬约束，不是可配置项。
        if (regexScripts.isNotEmpty() && config.regexExecute) {
            val chatIdx = msgs.indices.filter {
                PipelineRegexRouting.chatPlacementOf(msgs[it].slot) != null
            }
            val total = chatIdx.size
            chatIdx.forEachIndexed { ordinal, i ->
                val m = msgs[i]
                if (m.segments.isNotEmpty()) return@forEachIndexed
                val kind = PipelineRegexRouting.chatPlacementOf(m.slot) ?: return@forEachIndexed
                val depth = total - ordinal
                val selected = regexScripts.filter {
                    PipelineRegexRouting.applies(it, kind, depth, config)
                }
                if (selected.isNotEmpty()) {
                    // macroEval = ST engine.js:444（替换串拼装产物整体 substituteParams）
                    m.content = regexEngine.run(
                        m.content, selected, macroEval = { eng.apply(it) ?: it }).text
                }
            }
        }

        // ── 10. 最终宏替换（跨消息共享变量表；feedChat 时 user 消息一律换成 last_user）──
        ctx.input = lastUser
        eng.feedChat(msgs.map {
            MacroChatMessage(
                it.role,
                if (it.role == ROLE_USER && lastUser.isNotEmpty()) lastUser else it.content)
        })
        // 结构化历史行同样跳过宏改写（正文已在落库前烘焙过；再求值一次 = 二次变换）
        for (m in msgs) {
            if (m.segments.isEmpty()) m.content = eng.apply(m.content) ?: m.content
        }

        // ── 11. 丢空（结构化行即便正文空也必须留：它的工具段就是内容）──
        if (config.dropEmpty) msgs = msgs.filter { it.content.isNotBlank() || it.segments.isNotEmpty() }

        // ── 12. squash（三态：手动 squashSystem > 预设 squash_system_messages > false）──
        val squashOn = config.squashSystem
            ?: (preset?.modelParams?.squashSystemMessages ?: false)
        val finalMsgs = if (squashOn) squash(msgs) else msgs

        // ── 13. 采样参数 + 未替换宏（全文 = final 内容直接拼接）──
        val sampling = samplingOf(preset, config)
        val unresolved = eng.findUnresolved(finalMsgs.joinToString("") { it.content })
            .toSet().sorted()
        return PipelineResult(finalMsgs, sampling, unresolved, trace)
    }

    /**
     * 简单路线（**注入模式 = SIMPLE**——路线唯一权威 → st-boundary.md §1 第 5 条；PRESET 下内置
     * 预设也缺失的工程事故同样落此路 = 空注入同构）——助手级「系统提示」
     * 一条 system + 聊天历史，**零注入**；实现与完整语义见 [PromptSimpleRoute.build]（拆出守 300 行上限）。
     */
    fun buildSimple(
        card: PipelineCard,
        history: List<PipelineHistoryMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ): PipelineResult = PromptSimpleRoute.build(card, history, config)

    // ── 私有步骤 ──

    /** 对照 SLOT 构造：世界书两槽包 wi_format，卡字段四槽，personaDescription = 用户设定包 persona_format，main/jailbreak 条件覆盖。 */
    private fun buildSlots(
        preset: TavernPreset,
        cf: Map<String, String>,
        wi: PipelineWorldInfo.Outputs,
        persona: String,
    ): Map<String, String> {
        val fmt = preset.modelParams.wiFormat ?: ""
        val slots = mutableMapOf(
            "worldInfoBefore" to WorldBookLayout.formatWi(wi.wiBefore, fmt),
            "worldInfoAfter" to WorldBookLayout.formatWi(wi.wiAfter, fmt),
            "charDescription" to cf.getValue("description"),
            "charPersonality" to cf.getValue("personality"),
            "scenario" to cf.getValue("scenario"),
            "dialogueExamples" to cf.getValue("mes_example"),
            "personaDescription" to personaSlotOf(preset.modelParams.personaFormat, persona),
            // main 槽回落 = 预设仓库 main 的**原始** content（未过宏，对照 repo.get('main')）
            "main" to (preset.entries.firstOrNull { it.identifier == "main" }?.content ?: ""),
        )
        val main = cf.getValue("system_prompt")
        if (main.isNotBlank()) slots["main"] = main
        val jailbreak = cf.getValue("post_history_instructions")
        if (jailbreak.isNotBlank()) slots["jailbreak"] = jailbreak
        return slots
    }

    /** personaDescription 槽内容 = persona_format 包装用户设定（对照 ST Persona Description 提示部件；设定空 → 空槽 → 展开器跳过）。 */
    private fun personaSlotOf(format: String?, persona: String): String {
        if (persona.isBlank()) return ""
        val tpl = format?.takeIf { it.isNotBlank() } ?: PresetModelParams.DEFAULT_PERSONA_FORMAT
        return tpl.replace("{{persona}}", persona)
    }

    /**
     * 对照 squash 段：空 system 直接丢弃；可合并（system 且 slot 不在 [SQUASH_EXCLUDE]）
     * 的连续消息以 '\n' 并入上一可合并消息、slot 以 '+' 连接；非 system 或排除槽断链。
     *
     * ⚠ **结构化历史行永不被并入**（2026-10-28）：它们是 assistant/tool 的配对序列，
     * 吞进 system 串 = 工具结构当场蒸发。作为断链点处理，前后 system 各归各。
     */
    private fun squash(msgs: List<PipelineMessage>): List<PipelineMessage> {
        val out = mutableListOf<PipelineMessage>()
        var last: PipelineMessage? = null
        for (m in msgs) {
            if (m.role == ROLE_SYSTEM && m.content.isBlank()) continue
            if (m.segments.isNotEmpty()) {
                out += m
                last = null
                continue
            }
            val can = m.role == ROLE_SYSTEM && m.slot !in SQUASH_EXCLUDE
            val prev = last
            if (can && prev != null) {
                prev.content += "\n" + m.content
                prev.slot += "+" + m.slot
            } else {
                out += m
                last = if (can) m else null
            }
        }
        return out
    }

    /** 对照步骤 12：有预设且 use_preset_sampling → 预设根键（null 字段自然不进请求体）；否则 REQUEST 手动三件套。 */
    private fun samplingOf(preset: TavernPreset?, config: PipelineConfig): SamplingParams =
        if (preset != null && config.usePresetSampling) {
            val p = preset.modelParams
            SamplingParams(
                p.temperature, p.topP, p.topK, p.topA, p.minP,
                p.repetitionPenalty, p.frequencyPenalty, p.presencePenalty,
                p.maxTokens, p.stream)
        } else {
            SamplingParams(
                temperature = config.manualTemperature,
                maxTokens = config.manualMaxTokens,
                stream = config.manualStream)
        }
}

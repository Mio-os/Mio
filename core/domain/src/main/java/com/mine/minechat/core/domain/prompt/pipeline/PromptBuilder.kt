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

// ST 组装管线主编排（对照 st_pipeline/assembler.py 十三步）：给预设路线产出最终消息序列。
// buildSimple = 未绑预设时的原生简单路线，不属 ST 对拍面。
object PromptBuilder {

    // 卡校验失败消息前缀（后接逗号分隔空字段清单）。
    const val ERR_CARD_INVALID = "角色卡校验失败，不可挂载。空字段: "

    // 扩展提示词键（注入顺序 = 列表顺序，slot = 键名）。
    val EXT_KEYS = listOf(
        "1_memory", "2_floating_prompt", "3_vectors", "4_vectors_data_bank", "chromadb")

    // squash 排除槽位。
    private val SQUASH_EXCLUDE = setOf("newMainChat", "newChat", "groupNudge")

    private val regexEngine = RegexEngine()

    // 全链组装；preset 缺失或未启用时走裸卡回退。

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
        // 预喂聊天历史：供步骤 6/9 正则的 macroEval 钩子见聊天状态宏；步骤 10 会重喂覆盖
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

        // ── 9. 聊天消息正则（ST 路由：只跑 chatHistory· 槽，深度从最新 = 1）──
        // ⚠ 结构化历史行整体跳过：改写正文会破坏工具配对/签名，硬约束不可配置。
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

    // SIMPLE 模式入口：系统提示 + 历史，零注入；实现见 PromptSimpleRoute.build。

    fun buildSimple(
        card: PipelineCard,
        history: List<PipelineHistoryMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ): PipelineResult = PromptSimpleRoute.build(card, history, config)

    // ── 私有步骤 ──

    // SLOT 构造：世界书两槽包 wi_format，卡字段四槽，persona 按 persona_format 包装。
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

    // personaDescription 槽 = persona_format 包装用户设定；设定空 → 空槽 → 展开器跳过。
    private fun personaSlotOf(format: String?, persona: String): String {
        if (persona.isBlank()) return ""
        val tpl = format?.takeIf { it.isNotBlank() } ?: PresetModelParams.DEFAULT_PERSONA_FORMAT
        return tpl.replace("{{persona}}", persona)
    }

    // squash：连续可合并 system 以 '\n' 并入上一条；结构化历史行永不并入（工具配对不可吞）。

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

    // 采样参数：有预设且 use_preset_sampling → 预设根键；否则手动三件套。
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
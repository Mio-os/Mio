package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver
import com.mine.minechat.core.domain.prompt.preset.PresetExpander
import com.mine.minechat.core.domain.prompt.regex.RegexEngine
import com.mine.minechat.core.domain.prompt.worldbook.WorldBookCollector
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook

// ST 组装管线主编排（对照 st_pipeline/assembler.py 十三步）：给预设路线产出最终消息序列。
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

        // ── 3-4. 宏上下文 + 卡字段过宏（与开场白播种共用同源实现）──
        val ctx = macroContextOf(d, config)
        val eng = TavernMacroResolver(ctx)
        val cf = cfOf(d, eng)
        // 卡字段宏站位与旧槽位逐字节对齐：{{description}} 系宏取「过宏后」字段值（cfOf 同源），
        // 卡字段内嵌宏（如描述里写 {{char}}）在站位解析时已折叠，不留未替换残迹
        ctx.description = cf.getValue("description")
        ctx.personality = cf.getValue("personality")
        ctx.scenario = cf.getValue("scenario")
        ctx.mesExamplesRaw = cf.getValue("mes_example")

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
                slots = buildSlots(wi),
                history = hist.map {
                    PresetExpander.ChatHistoryLine(it.role, it.content, it.segments, it.reasoning, it.thinkingSignatures, it.videos)
                },
                depthGroups = wi.depthGroups,
                onlyEnabled = config.presetOnlyEnabled,
            )
            msgs = r.msgs.map { PipelineMessage(it.role, it.content, it.slot, it.segments, it.reasoning, it.thinkingSignatures, it.videos) }
            trace = r.trace
        } else {
            msgs = buildList {
                add(PipelineMessage(ROLE_SYSTEM, cf.getValue("description"), "charDescription"))
                hist.forEach {
                    add(PipelineMessage(it.role, it.content, "chatHistory·${it.role}", it.segments, it.reasoning, it.thinkingSignatures, it.videos))
                }
            }
            trace = emptyList()
        }

        // ── 7.5 管线级系统提示覆盖（MineChat 原生，2026-11-11）：非空时作为首条 system 消息注入。
        // 按轮指令通道（流程节点 prompt）；常驻系统提示的载体是预设，不经卡字段。
        if (config.systemPromptOverride.isNotBlank()) {
            msgs = listOf(PipelineMessage(ROLE_SYSTEM, config.systemPromptOverride, "systemOverride")) + msgs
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

        // ── 11. 丢空（结构化行即便正文空也必须留：它的工具段就是内容；思考回传行同理）──
        if (config.dropEmpty) {
            msgs = msgs.filter { it.content.isNotBlank() || it.segments.isNotEmpty() || it.reasoning.isNotEmpty() || it.videos.isNotEmpty() }
        }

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

    // ── 私有步骤 ──

    // SLOT 构造：世界书两槽 = 唯一结构性盒子；main/jailbreak 已退役——系统提示由预设条目承载（卡指令宏站位已删）。
    private fun buildSlots(wi: PipelineWorldInfo.Outputs): Map<String, String> = mapOf(
        "worldInfoBefore" to wi.wiBefore,
        "worldInfoAfter" to wi.wiAfter,
    )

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
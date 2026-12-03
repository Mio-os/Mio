package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.macro.MacroChatMessage
import com.mine.mio.core.domain.prompt.macro.TavernMacroResolver
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.prompt.preset.PresetExpander
import com.mine.mio.core.model.TavernPreset

// 单轨上下文编译器：预设展开 + 统一宏求值 + 空块裁剪 + 可选 system 合并（零世界书、零发包侧正则）。
object PromptBuilder {

    const val ERR_CARD_INVALID = "角色卡校验失败，不可挂载。空字段: "

    private val SQUASH_EXCLUDE = setOf("newMainChat", "newChat", "groupNudge")
    private val EXCESS_BLANK_LINES = Regex("""\n{3,}""")

    fun build(
        card: PipelineCard,
        preset: TavernPreset?,
        history: List<PipelineHistoryMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ): PipelineResult {
        // 1. 卡校验 + 字段覆盖
        var d = card
        val bad = config.cardRequire.filter { (d.field(it) ?: "").isBlank() }
        if (bad.isNotEmpty()) {
            throw IllegalArgumentException(ERR_CARD_INVALID + bad.joinToString(", "))
        }
        for ((k, v) in config.cardOverride) if (v.isNotEmpty()) d = d.withField(k, v)

        // 2. 宏上下文 + 卡字段过宏
        val ctx = macroContextOf(d, config)
        val eng = TavernMacroResolver(ctx)
        val cf = cfOf(d, eng)
        ctx.description = cf.getValue("description")
        ctx.personality = cf.getValue("personality")
        ctx.scenario = cf.getValue("scenario")
        ctx.mesExamplesRaw = cf.getValue("mes_example")

        // 3. 聊天历史构造
        val hist = buildHist(history, cf.getValue("first_mes"), config.historyWrap)
        val lastUser = hist.lastOrNull { it.role == ROLE_USER }?.raw ?: ""
        eng.feedChat(hist.map { MacroChatMessage(it.role, it.raw) })

        // 4. 预设展开（始终显式预设；传 null 时回落默认预设骨架）
        val activePreset = if (config.presetEnabled) preset ?: DefaultPresetFactory.createMinimal() else null
        var msgs: List<PipelineMessage>
        val trace: List<PresetExpander.PresetTrace>
        if (activePreset != null) {
            val r = PresetExpander.expand(
                entries = activePreset.entries.filter { it.mounted }.sortedBy { it.entryIndex },
                history = hist.map {
                    PresetExpander.ChatHistoryLine(
                        it.role, it.content, it.segments, it.reasoning,
                        it.thinkingSignatures, it.images, it.videos,
                    )
                },
                onlyEnabled = config.presetOnlyEnabled,
            )
            msgs = r.msgs.map {
                PipelineMessage(
                    it.role, it.content, it.slot, it.segments,
                    it.reasoning, it.thinkingSignatures, it.images, it.videos,
                )
            }
            trace = r.trace
        } else {
            msgs = buildList {
                add(PipelineMessage(ROLE_SYSTEM, cf.getValue("description"), "charDescription"))
                hist.forEach {
                    add(
                        PipelineMessage(
                            it.role, it.content, "chatHistory·${it.role}",
                            it.segments, it.reasoning, it.thinkingSignatures, it.images, it.videos,
                        ),
                    )
                }
            }
            trace = emptyList()
        }

        // 5. 管线级系统提示覆盖（按轮指令，如流程/任务覆盖；非空时置首条 system 消息）
        if (config.systemPromptOverride.isNotBlank()) {
            msgs = listOf(PipelineMessage(ROLE_SYSTEM, config.systemPromptOverride, "systemOverride")) + msgs
        }

        // 6. 最终宏替换（跨消息共享变量表；结构化工具历史行跳过宏改写）
        ctx.input = lastUser
        eng.feedChat(
            msgs.map {
                MacroChatMessage(
                    it.role,
                    if (it.role == ROLE_USER && lastUser.isNotEmpty()) lastUser else it.content,
                )
            },
        )
        for (m in msgs) {
            if (m.segments.isEmpty()) {
                val evaluated = eng.apply(m.content) ?: m.content
                // 预设块内多宏拼接（如 {{memory_global}}\n\n{{memory_assistant}}\n\n{{memory_session}}）
                // 若部分为空，自动折合多余空行并修剪首尾空白；历史行原文不动。
                m.content = if (m.slot.startsWith("chatHistory·") || !config.dropEmpty) {
                    evaluated
                } else {
                    evaluated.replace(EXCESS_BLANK_LINES, "\n\n").trim()
                }
            }
        }

        // 7. 丢空（结构化工具行/多模态行/思考回传行即便正文空也保留）
        if (config.dropEmpty) {
            msgs = msgs.filter {
                it.content.isNotBlank() || it.segments.isNotEmpty() || it.reasoning.isNotEmpty() ||
                    it.images.isNotEmpty() || it.videos.isNotEmpty()
            }
        }

        val finalMsgs = if (config.squashSystem || activePreset?.squashSystemMessages == true) squash(msgs) else msgs
        val unresolved = eng.findUnresolved(finalMsgs.joinToString("") { it.content })
            .toSet().sorted()
        return PipelineResult(finalMsgs, unresolved, trace)
    }

    private fun squash(msgs: List<PipelineMessage>): List<PipelineMessage> {
        val out = mutableListOf<PipelineMessage>()
        var last: PipelineMessage? = null
        for (m in msgs) {
            val isInstruction = m.role == ROLE_SYSTEM || m.role == ROLE_DEVELOPER
            if (isInstruction && m.content.isBlank()) continue
            if (m.segments.isNotEmpty()) {
                out += m
                last = null
                continue
            }
            val can = isInstruction && m.slot !in SQUASH_EXCLUDE
            val prev = last
            if (can && prev != null && prev.role == m.role) {
                prev.content += "\n" + m.content
                prev.slot += "+" + m.slot
            } else {
                out += m
                last = if (can) m else null
            }
        }
        return out
    }
}

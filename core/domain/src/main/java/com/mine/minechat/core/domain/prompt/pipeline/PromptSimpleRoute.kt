package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver

/** 简单路线系统提示的槽位标签（不进 [PipelineRegexRouting] 的聊天槽名单）。 */
private const val SLOT_SIMPLE_SYSTEM = "simpleSystem"

/**
 * 简单路线组装（公开入口 = [PromptBuilder.buildSimple]；路线唯一权威 = **注入模式 SIMPLE**，
 * 铁律 → st-boundary.md §1 第 5 条）——**最上方一条 system(系统提示) + 聊天历史**，零注入、
 * 绑定不消费；PRESET 模式下内置预设也缺失的工程事故同样落此路（空注入同构）。
 *
 * ST 无对应物（ST 恒有一份 prompt collection，不存在"无预设"态）⇒ 本条不属四件套范围、
 * 不与 [PromptBuilder.build] 的十三步对拍。build() 里 `preset == null` 的裸卡回退分支（Python 参照形态、
 * 发 charDescription）保持一字不动——**两条不是同一条路**。
 *
 * 步骤：1 卡校验 → 2 字段覆盖 → 3 宏上下文 → 4 CF 过宏 → 5 历史（[buildHist] 同款：nz /
 * from_card 回落开场白 / strip 非空 / historyWrap）→ 6 系统提示单条 system（slot
 * [SLOT_SIMPLE_SYSTEM]；**空则一条 system 都不发**，不兜底任何默认文本）→ 7 最终宏（同 build
 * 步骤 10：feedChat 后 user 行一律换 last_user）→ 8 丢空 → 9 手动采样 + 未替换宏。
 *
 * ⭐ **零注入是结构保证**：本函数不接受 预设 / 世界书 / 正则 / 扩展提示词 任何入参——
 * 预设展开、世界书子链、聊天消息正则、squash 在物理上不可能发生（无需运行时闸门）；
 * 采样恒取 [PipelineConfig.manualTemperature] 三件套（无预设 ⇒ 无预设采样档）。
 * 宏引擎照常参与（{{char}}/{{user}}/变量/聊天状态宏属文本层基础设施，非"注入"）。
 *
 * 拆到本文件守 300 行硬上限；共用步骤见 [PromptBuildSteps]。
 */
internal object PromptSimpleRoute {

    fun build(
        card: PipelineCard,
        history: List<PipelineHistoryMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ): PipelineResult {
        // ── 1-2. 卡校验 + 字段覆盖（与 build 同款闸门与文案）──
        var d = card
        val bad = config.cardRequire.filter { (d.field(it) ?: "").isBlank() }
        if (bad.isNotEmpty()) {
            throw IllegalArgumentException(PromptBuilder.ERR_CARD_INVALID + bad.joinToString(", "))
        }
        for ((k, v) in config.cardOverride) if (v.isNotEmpty()) d = d.withField(k, v)

        // ── 3-4. 宏上下文 + CF 过宏 ──
        val ctx = macroContextOf(d, config)
        val eng = TavernMacroResolver(ctx)
        val cf = cfOf(d, eng)

        // ── 5. 历史（同 buildHist：from_card 空 assistant 消息回落开场白、strip 非空保留）──
        val hist = buildHist(history, cf.getValue("first_mes"), config.historyWrap)
        val lastUser = hist.lastOrNull { it.role == ROLE_USER }?.raw ?: ""
        eng.feedChat(hist.map { MacroChatMessage(it.role, it.raw) })

        // ── 6. 系统提示（最上方单条 system；空 = 不产 system 消息）──
        val msgs = mutableListOf<PipelineMessage>()
        val system = cf.getValue("system_prompt")
        if (system.isNotBlank()) msgs += PipelineMessage(ROLE_SYSTEM, system, SLOT_SIMPLE_SYSTEM)
        hist.forEach {
            msgs += PipelineMessage(it.role, it.content, "chatHistory·${it.role}", it.segments)
        }

        // ── 7. 最终宏（跨消息共享变量表；user 消息一律换 last_user，同 build 步骤 10）──
        // ⚠ 结构化历史行跳过（2026-10-28）：带工具配对/思考签名的行改正文即 400。
        ctx.input = lastUser
        eng.feedChat(msgs.map {
            MacroChatMessage(
                it.role,
                if (it.role == ROLE_USER && lastUser.isNotEmpty()) lastUser else it.content)
        })
        for (m in msgs) {
            if (m.segments.isEmpty()) m.content = eng.apply(m.content) ?: m.content
        }

        // ── 8-9. 丢空 → 手动采样 + 未替换宏（无预设 ⇒ 不 squash、无预设采样档）──
        val finalMsgs = if (config.dropEmpty) {
            msgs.filter { it.content.isNotBlank() || it.segments.isNotEmpty() }
        } else {
            msgs
        }
        val sampling = SamplingParams(
            temperature = config.manualTemperature,
            maxTokens = config.manualMaxTokens,
            stream = config.manualStream)
        val unresolved = eng.findUnresolved(finalMsgs.joinToString("") { it.content })
            .toSet().sorted()
        return PipelineResult(finalMsgs, sampling, unresolved, emptyList())
    }
}
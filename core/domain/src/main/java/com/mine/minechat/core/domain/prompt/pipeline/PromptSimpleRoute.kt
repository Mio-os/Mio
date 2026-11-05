package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.macro.MacroChatMessage
import com.mine.minechat.core.domain.prompt.macro.TavernMacroResolver

// 简单路线系统提示的槽位标签（不进聊天槽名单）。
private const val SLOT_SIMPLE_SYSTEM = "simpleSystem"

// 简单路线组装（公开入口 = PromptBuilder.buildSimple）：最上方一条 system(系统提示) + 聊天历史，零注入。
// 零注入是结构保证：不接受预设/世界书/正则/扩展提示词入参；结构化历史行照旧原样回放。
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
        // ⚠ 结构化历史行跳过：带工具配对/思考签名的行改正文即 400。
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
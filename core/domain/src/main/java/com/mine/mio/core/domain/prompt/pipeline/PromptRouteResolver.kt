package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset

// 提示词工程载荷解析入口：生效配置与预设载荷只准经本对象判定，禁止调用点直读 presetId。
// resolvePreset：显式绑定可解析 → CONFIG；未绑（空串）或悬空 → null（由标准 Agent 钩子管线组装）。
// 仅当调用方显式提供 builtin 回退时才落 BUILTIN（默认不回退）。
object PromptRouteResolver {

    // 生效配置：会话快照优先；null = 新聊天/坏 JSON 哨兵 ⇒ 助手当前值定型回退一次。
    fun effectiveConfig(config: SessionConfig?, assistant: Assistant): SessionConfig =
        AgentConfigResolver.sessionSnapshot(config, assistant)

    // 载荷来源层（UI / 诊断显示「用的哪份」的依据）。
    enum class PayloadSource { CONFIG, BUILTIN }

    // 解析出的生效预设 + 来源层。
    data class Payload(val preset: TavernPreset, val source: PayloadSource)

    // 载荷解析（查库经 lookup，默认不回退内置预设；未绑定返回 null 进入标准 Agent 无预设模式）。
    suspend fun resolvePreset(
        configPresetId: String,
        lookup: suspend (String) -> TavernPreset?,
        builtin: suspend () -> TavernPreset? = { null },
    ): Payload? {
        configPresetId.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.CONFIG) }
        }
        return builtin()?.let { Payload(it, PayloadSource.BUILTIN) }
    }
}

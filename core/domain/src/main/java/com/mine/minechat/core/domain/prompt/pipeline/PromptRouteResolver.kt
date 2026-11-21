package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.session.AgentConfigResolver
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset

// 提示词工程载荷解析入口：生效配置与预设载荷只准经本对象判定，禁止调用点直读 presetId。
// resolvePreset：快照绑定可解析 → CONFIG；未绑/悬空 → 内置默认；再缺失 → null（调用方兜底报错）。
object PromptRouteResolver {

    // 生效配置：会话快照优先；null = 新聊天/坏 JSON 哨兵 ⇒ 助手当前值定型回退一次。
    fun effectiveConfig(config: SessionConfig?, assistant: Assistant): SessionConfig =
        AgentConfigResolver.sessionSnapshot(config, assistant)

    // 载荷来源层（UI 显示「用的哪份」的依据）。
    enum class PayloadSource { CONFIG, BUILTIN }

    // 解析出的生效预设 + 来源层。
    data class Payload(val preset: TavernPreset, val source: PayloadSource)

    // 载荷解析（查库经 lookup，内置预设经 builtin，均由调用方注入）。
    suspend fun resolvePreset(
        configPresetId: String,
        lookup: suspend (String) -> TavernPreset?,
        builtin: suspend () -> TavernPreset?,
    ): Payload? {
        configPresetId.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.CONFIG) }
        }
        return builtin()?.let { Payload(it, PayloadSource.BUILTIN) }
    }
}

package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.session.AgentConfigResolver
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset

// 提示词工程载荷解析入口：生效配置与预设载荷只准经本对象判定，禁止调用点直读 presetId。
// 单轨规范：始终存在显式可视化预设；未绑定（空串）或悬空引用统一回落内置默认预设（builtin_default → DefaultPresetFactory）。
object PromptRouteResolver {

    fun effectiveConfig(config: SessionConfig?, assistant: Assistant): SessionConfig =
        AgentConfigResolver.sessionSnapshot(config, assistant)

    enum class PayloadSource { CONFIG, BUILTIN }

    data class Payload(val preset: TavernPreset, val source: PayloadSource)

    suspend fun resolvePreset(
        configPresetId: String,
        lookup: suspend (String) -> TavernPreset?,
        builtin: (suspend () -> TavernPreset)? = null,
    ): Payload {
        configPresetId.takeIf { it.isNotBlank() }?.let { id ->
            lookup(id)?.let { return Payload(it, PayloadSource.CONFIG) }
        }
        val resolved = builtin?.invoke() ?: lookup(BUILTIN_PRESET_ID) ?: DefaultPresetFactory.createMinimal()
        return Payload(resolved, PayloadSource.BUILTIN)
    }
}

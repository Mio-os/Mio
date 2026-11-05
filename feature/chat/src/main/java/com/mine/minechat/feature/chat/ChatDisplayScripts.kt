package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.prompt.pipeline.PromptRouteResolver
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

// 显示端正则脚本流：任一绑定脚本（助手私有 / 预设内置 / 引用全局）编辑、增删、启停 → 流重发射 → 渲染端即时换肤。
// 三级收集与 prompt 侧同口径（注入模式唯一权威）：预设内置只在 PRESET 收集；助手私有与引用全局不受模式影响。
// 产物只喂显示通道（DisplayRegexTransformer），prompt 管线不消费。
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDisplayScripts(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val regexRepo: RegexRepository,
    private val sessionRepo: SessionRepository,
) {

    // 当前会话的配置快照（null = 新聊天未落库态 ⇒ effectiveConfig 回退助手当前值一次）。
    private val sessionConfig: Flow<SessionConfig?> = selection.selectedSessionId
        .flatMapLatest { sid ->
            if (sid.isNullOrBlank()) flowOf(null)
            else sessionRepo.observeById(sid).map { it?.config }
        }

    val scripts: Flow<List<RegexScript>> =
        combine(currentAssistant(), sessionConfig, presetRepo.presets) { assistant, config, headers ->
            // 未选中助手（理论不可达）⇒ 空包兜底：三级全空产出零脚本
            val cfg = assistant?.let { PromptRouteResolver.effectiveConfig(config, it) } ?: SessionConfig()
            Triple(assistant, cfg, headers)
        }
            .distinctUntilChanged()
            .flatMapLatest { (assistant, cfg, headers) ->
                // #47 零引用：开关与引用全读会话快照（助手流仅供 effectiveConfig 哨兵回退）
                val privateFlow: Flow<List<RegexScript>> =
                    if (assistant != null && cfg.regexEnabled) regexRepo.observeByOwner(assistant.id)
                    else flowOf(emptyList())
                // 预设内置脚本 = 绑定载荷的一部分：仅 PRESET 收集（口径同组装侧；SIMPLE 下绑定不消费）
                val presetFlow: Flow<List<RegexScript>> =
                    if (cfg.promptMode == PromptMode.PRESET) {
                        val presetId = resolvePresetId(cfg.presetId, headers)
                        if (presetId != null) regexRepo.observeByPreset(presetId) else flowOf(emptyList())
                    } else {
                        flowOf(emptyList())
                    }
                combine(privateFlow, presetFlow, regexRepo.globalScripts) { privateScripts, presetScripts, globals ->
                    buildList {
                        addAll(privateScripts)
                        addAll(presetScripts)
                        val byId = globals.associateBy { it.id }
                        cfg.referencedRegexScriptIds.forEach { id -> byId[id]?.let { add(it) } }
                    }
                }
            }

    // 当前助手实体流（助手表任何变化实时重发射；未选中 → null）。
    private fun currentAssistant(): Flow<Assistant?> =
        combine(selection.currentAssistantId, assistantRepo.assistants) { id, list ->
            list.firstOrNull { it.id == id }
        }.distinctUntilChanged()

    // 预设内置脚本取值口径：头表在案才返回，悬空/未绑 = null；仅 PRESET 模式被消费。
    private fun resolvePresetId(configPresetId: String, headers: List<TavernPreset>): String? =
        configPresetId.takeIf { bound -> headers.any { header -> header.id == bound } }
}

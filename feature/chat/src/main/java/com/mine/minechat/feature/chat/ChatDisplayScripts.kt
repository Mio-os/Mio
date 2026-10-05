package com.mine.minechat.feature.chat

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * 显示端正则脚本流（方案 B 显示通道的响应式收集面，设计档案 design/功能/显示正则通道/方案.md）：
 * 任一绑定脚本（助手私有 / 预设内置 / 引用全局）编辑、增删、启停 → Room Flow 重发射 →
 * 渲染端即时重组换肤（对照 ST regex/index.js :390-392/:560/:711——任何脚本变更触发
 * reloadCurrentChat 全量重渲染；本 App 经 Compose 状态流达成同语义，无需重载会话）。
 *
 * 三级收集与 prompt 侧 [ChatPromptAssembler]（:75-79）同序：
 * 助手私有（受 [Assistant.regexEnabled] 总开关门控）→ 预设内置（口径见 [resolvePresetId]）→
 * 引用全局（按 referencedRegexScriptIds 序、缺失跳过，RegexRepository.getByIds 同语义）。
 *
 * 与 prompt 侧的差异仅在读取形态：prompt 侧每次生成一次性 suspend 读；此流为持续订阅——
 * 脚本表 / 助手表（regexEnabled、引用增删、presetId 换绑）/ 预设头表（默认换位、删预设）
 * 任一变化都实时反映。产物只喂显示通道（DisplayRegexTransformer），prompt 管线不消费。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatDisplayScripts(
    private val selection: ChatSelection,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val regexRepo: RegexRepository,
) {

    val scripts: Flow<List<RegexScript>> =
        combine(currentAssistant(), presetRepo.presets) { assistant, headers ->
            assistant to resolvePresetId(assistant, headers)
        }
            .distinctUntilChanged()
            .flatMapLatest { (assistant, presetId) ->
                val privateFlow: Flow<List<RegexScript>> =
                    if (assistant != null && assistant.regexEnabled) regexRepo.observeByOwner(assistant.id)
                    else flowOf(emptyList())
                val presetFlow: Flow<List<RegexScript>> =
                    if (presetId != null) regexRepo.observeByPreset(presetId)
                    else flowOf(emptyList())
                combine(privateFlow, presetFlow, regexRepo.globalScripts) { privateScripts, presetScripts, globals ->
                    buildList {
                        addAll(privateScripts)
                        addAll(presetScripts)
                        val byId = globals.associateBy { it.id }
                        assistant?.referencedRegexScriptIds?.forEach { id -> byId[id]?.let { add(it) } }
                    }
                }
            }

    /** 当前助手实体流（助手表任何变化——含开关/引用/换绑——实时重发射；未选中 → null）。 */
    private fun currentAssistant(): Flow<Assistant?> =
        combine(selection.currentAssistantId, assistantRepo.assistants) { id, list ->
            list.firstOrNull { it.id == id }
        }.distinctUntilChanged()

    /**
     * 预设内置脚本取值口径（同 2026-09-23 起组装侧的路线分叉，st-boundary.md §路线分叉）：
     * 绑定有效（头表在案）→ 绑定 id；**未绑 / 悬空（预设已删）→ null = 无预设内置脚本**
     * （旧的"库默认预设"回落列 `is_default` 无写入方、恒空，组装侧亦已铲除该回落；
     * 未绑定助手整体走简单路线：无预设 ⇒ 无预设内置脚本）。
     */
    private fun resolvePresetId(assistant: Assistant?, headers: List<TavernPreset>): String? {
        if (assistant == null) return null
        val bound = assistant.presetId
        if (bound.isNotBlank() && headers.any { it.id == bound }) return bound
        return headers.firstOrNull { it.isDefault }?.id
    }
}

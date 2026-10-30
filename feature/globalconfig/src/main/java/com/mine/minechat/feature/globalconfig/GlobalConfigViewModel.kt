package com.mine.minechat.feature.globalconfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** 全局种子的订阅超时（离屏后保留 5s，来回切页不重订阅、不闪空值）。 */
private const val StopTimeoutMillis = 5_000L

/**
 * 全局配置页 VM：唯一写口 = [ConfigRepository.updateGlobal]（读-改-写一条路，仓库侧同值早退 ⇒
 * 重拨同一档位零落库）。本页**不碰助手/会话**——种子只在新建助手时被物化一次。
 *
 * 每个 setter 只动自己那一键（`copy`），不整包重建：任何 setter 都读当前库里那一份再改，
 * 因此页面停留在旧快照时也不会把别的键写回旧值。
 *
 * 世界书 / 正则 / 知识库 / 工作环境 / 生图模型五处是**单绑定**（全 App 1:1 口径）：
 * 绑定 = `listOf(id)` / id，长按解绑 = 空列表 / 空串；`worldBookEnabled` / `regexEnabled` 本页不碰
 * （那两列的 UI 不存在——绑定的语义是「绑了就是开」，见 BindingBubble KDoc）。
 */
class GlobalConfigViewModel(
    private val configRepository: ConfigRepository,
    presetRepository: PresetRepository,
    worldBookRepository: WorldBookRepository,
    regexRepository: RegexRepository,
    knowledgeBaseRepository: KnowledgeBaseRepository,
    workEnvRepository: WorkEnvRepository,
    modelRepository: ModelRepository,
) : ViewModel() {

    val uiState: StateFlow<GlobalConfigUiState> = combine(
        combine(configRepository.observeGlobal(), presetRepository.presets, ::Pair),
        combine(
            worldBookRepository.globalWorldBooks,
            regexRepository.globalScripts,
            knowledgeBaseRepository.knowledgeBases,
        ) { worldBooks, regexScripts, knowledgeBases ->
            Triple(worldBooks, regexScripts, knowledgeBases)
        },
        combine(workEnvRepository.workEnvs, modelRepository.models, ::Pair),
    ) { (config, presets), (worldBooks, regexScripts, knowledgeBases), (workEnvs, models) ->
        GlobalConfigUiState(
            config = config,
            presets = presets,
            worldBooks = worldBooks,
            regexScripts = regexScripts,
            knowledgeBases = knowledgeBases,
            workEnvs = workEnvs,
            models = models,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(StopTimeoutMillis),
        initialValue = GlobalConfigUiState(),
    )

    fun onPromptModeSelect(mode: PromptMode) = write { it.copy(promptMode = mode) }

    fun onTemperatureSelect(value: Float?) = write { it.copy(temperature = value) }

    fun onTopPSelect(value: Float?) = write { it.copy(topP = value) }

    // ---- 上下文压缩 ----

    /**
     * 压缩方式枚举（true = 自动）：**存储派生，不新增键**——切手动 = 触发档归 [COMPRESS_TRIGGER_PERCENT_OFF]，
     * 切自动 = 原本关着则落默认档 [DEFAULT_COMPRESS_TRIGGER_PERCENT]，已开着保持原档不动。
     */
    fun onCompressModeSelect(auto: Boolean) = write {
        if (auto) {
            it.copy(
                compressTriggerPercent =
                    if (it.compressTriggerPercent > 0) it.compressTriggerPercent
                    else DEFAULT_COMPRESS_TRIGGER_PERCENT,
            )
        } else {
            it.copy(compressTriggerPercent = COMPRESS_TRIGGER_PERCENT_OFF)
        }
    }

    fun onCompressTriggerSelect(value: Int) = write { it.copy(compressTriggerPercent = value) }

    fun onCompressKeepSelect(value: Int) = write { it.copy(compressKeepPercent = value) }

    fun onCompressRatioSelect(value: Int) = write { it.copy(compressRatio = value) }

    fun onCompressModelSelect(modelId: String) = write { it.copy(compressModelId = modelId) }

    /** 全局默认聊天模型：只进 GLOBAL 种子，新建助手物化进 assistant.modelId。 */
    fun onChatModelSelect(modelId: String) = write { it.copy(chatModelId = modelId) }

    fun onPresetSelect(presetId: String) = write { it.copy(presetId = presetId) }

    fun onWorldBookSelect(id: String) = write { it.copy(referencedWorldBookIds = listOf(id)) }

    fun onWorldBookClear() = write { it.copy(referencedWorldBookIds = emptyList()) }

    fun onRegexSelect(id: String) = write { it.copy(referencedRegexScriptIds = listOf(id)) }

    fun onRegexClear() = write { it.copy(referencedRegexScriptIds = emptyList()) }

    fun onKnowledgeBaseSelect(id: String) = write { it.copy(knowledgeBaseId = id) }

    fun onWorkEnvSelect(id: String) = write { it.copy(workenvId = id) }

    fun onImageModelSelect(id: String) = write { it.copy(imageModelId = id) }

    private fun write(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch { configRepository.updateGlobal(transform) }
    }
}

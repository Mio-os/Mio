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

    fun onCompressModelSelect(modelId: String) = write { it.copy(compressModelId = modelId) }

    fun onCompressTriggerSelect(percent: Int) = write { it.copy(compressTriggerPercent = percent) }

    fun onCompressKeepSelect(percent: Int) = write { it.copy(compressKeepPercent = percent) }

    fun onCompressTargetSelect(tokens: Int) = write { it.copy(compressTargetTokens = tokens) }

    fun onPresetSelect(presetId: String) = write { it.copy(presetId = presetId) }

    fun onWorldBookEnabledToggle(enabled: Boolean) = write { it.copy(worldBookEnabled = enabled) }

    fun onWorldBooksSelect(ids: List<String>) = write { it.copy(referencedWorldBookIds = ids) }

    fun onRegexEnabledToggle(enabled: Boolean) = write { it.copy(regexEnabled = enabled) }

    fun onRegexScriptsSelect(ids: List<String>) = write { it.copy(referencedRegexScriptIds = ids) }

    fun onKnowledgeBaseSelect(id: String) = write { it.copy(knowledgeBaseId = id) }

    fun onWorkEnvSelect(id: String) = write { it.copy(workenvId = id) }

    fun onImageModelSelect(id: String) = write { it.copy(imageModelId = id) }

    /** 恢复出厂：整包回 `SessionConfig()`（= 列缺省 / 读时兜底的那一份，与「从未配置过」逐键等价）。 */
    fun onResetToFactory() = write { SessionConfig() }

    private fun write(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch { configRepository.updateGlobal(transform) }
    }
}

package com.mine.minechat.feature.globalconfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.ConfigRepository
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.KnowledgeBaseRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.model.toggleGroupBinding
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.COMPRESS_TRIGGER_PERCENT_OFF
import com.mine.minechat.core.model.DEFAULT_COMPRESS_TRIGGER_PERCENT
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 全局种子的订阅超时（离屏后保留 5s，来回切页不重订阅）。
private const val StopTimeoutMillis = 5_000L

// 全局配置页 VM：唯一写口 = ConfigRepository.updateGlobal 读-改-写；每个 setter 只动自己那一键，不碰助手/会话。
class GlobalConfigViewModel(
    private val configRepository: ConfigRepository,
    presetRepository: PresetRepository,
    worldBookRepository: WorldBookRepository,
    regexRepository: RegexGroupRepository,
    knowledgeBaseRepository: KnowledgeBaseRepository,
    workEnvRepository: WorkEnvRepository,
    modelRepository: ModelRepository,
    flowRepository: FlowRepository,
    videos: com.mine.minechat.core.domain.repository.VideoProfileRepository,
    advanced: com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository,
) : ViewModel() {

    val uiState: StateFlow<GlobalConfigUiState> = combine(
        combine(configRepository.observeGlobal(), presetRepository.presets, ::Pair),
        combine(
            worldBookRepository.globalWorldBooks,
            regexRepository.groupsWithCount.map { groups -> groups.filter { it.ownerAssistantId == null } },
            knowledgeBaseRepository.knowledgeBases,
        ) { worldBooks, regexScripts, knowledgeBases ->
            Triple(worldBooks, regexScripts, knowledgeBases)
        },
        combine(workEnvRepository.workEnvs, modelRepository.models, ::Pair),
        combine(flowRepository.flows, advanced.profiles, videos.profiles, ::Triple),
    ) { (config, presets), (worldBooks, regexScripts, knowledgeBases), (workEnvs, models), (flows, advancedProfiles, videoProfiles) ->
        GlobalConfigUiState(
            config = config,
            presets = presets,
            worldBooks = worldBooks,
            regexScripts = regexScripts,
            knowledgeBases = knowledgeBases,
            workEnvs = workEnvs,
            models = models,
            flows = flows,
            advancedProfiles = advancedProfiles,
            videoProfiles = videoProfiles,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(StopTimeoutMillis),
        initialValue = GlobalConfigUiState(),
    )


    // ---- 上下文压缩 ----
    // 压缩方式枚举（true = 自动）：存储派生不新增键，切手动 = 触发档归 OFF，切自动 = 关着落默认档。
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

    // 全局默认聊天模型：只进 GLOBAL 种子，新建助手物化进 assistant.modelId。
    fun onChatModelSelect(modelId: String) = write { it.copy(chatModelId = modelId) }

    fun onPresetSelect(presetId: String) = write { it.copy(presetId = presetId) }

    fun onWorldBookSelect(id: String) = write {
        it.copy(worldBookGroupIds = it.worldBookGroupIds.toggleGroupBinding(id, keepLast = true))
    }

    fun onWorldBookClear() = write { it.copy(worldBookGroupIds = emptyList()) }

    fun onRegexSelect(id: String) = write {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true))
    }

    fun onRegexClear() = write { it.copy(regexGroupIds = emptyList()) }

    fun onKnowledgeBaseSelect(id: String) = write { it.copy(knowledgeBaseId = id) }

    fun onWorkEnvSelect(id: String) = write { it.copy(workenvId = id) }

    fun onAdvancedImageSelect(id: String) = write { it.copy(advancedImageProfileId = id) }
    fun onVideoSelect(id: String) = write { it.copy(videoProfileId = id) }
    fun onImageModelSelect(id: String) = write { it.copy(imageModelId = id) }

    fun onFlowSelect(id: String) = write { it.copy(flowId = id) }

    private fun write(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch { configRepository.updateGlobal(transform) }
    }
}

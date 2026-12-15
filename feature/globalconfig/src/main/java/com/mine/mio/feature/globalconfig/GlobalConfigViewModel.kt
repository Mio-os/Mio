package com.mine.mio.feature.globalconfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.model.toggleGroupBinding
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.SessionConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 全局种子的订阅超时（离屏后保留 5s，来回切页不重订阅）。
private const val StopTimeoutMillis = 5_000L

// 全局配置页 VM：唯一写口 = ConfigRepository.updateGlobal 读-改-写；每个 setter 只动自己那一键，不碰助手/会话。
class GlobalConfigViewModel(
    private val configRepository: ConfigRepository,
    assistantRepository: AssistantRepository,
    presetRepository: PresetRepository,
    regexRepository: RegexGroupRepository,
    knowledgeBaseRepository: KnowledgeBaseRepository,
    workEnvRepository: WorkEnvRepository,
    modelRepository: ModelRepository,
    videos: com.mine.mio.core.domain.repository.VideoProfileRepository,
    advanced: com.mine.mio.core.domain.repository.AdvancedImageProfileRepository,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val serverStateFlow = serverNodes?.activeState ?: flowOf(ActiveServerState())

    val uiState: StateFlow<GlobalConfigUiState> = combine(
        combine(
            configRepository.observeGlobal(),
            assistantRepository.assistants.onStart { emit(emptyList()) },
            presetRepository.presets.onStart { emit(emptyList()) },
            ::Triple,
        ),
        combine(
            regexRepository.groupsWithCount
                .map { groups -> groups.filter { it.ownerAssistantId == null } }
                .onStart { emit(emptyList()) },
            knowledgeBaseRepository.knowledgeBases.onStart { emit(emptyList()) },
            ::Pair,
        ),
        combine(
            workEnvRepository.workEnvs.onStart { emit(emptyList()) },
            modelRepository.models.onStart { emit(emptyList()) },
            ::Pair,
        ),
        combine(
            advanced.profiles.onStart { emit(emptyList()) },
            videos.profiles.onStart { emit(emptyList()) },
            serverStateFlow,
            ::Triple,
        ),
    ) { (config, assistants, presets), (regexScripts, knowledgeBases), (workEnvs, models), (advancedProfiles, videoProfiles, server) ->
        GlobalConfigUiState(
            config = config,
            assistants = assistants,
            presets = presets,
            regexScripts = regexScripts,
            knowledgeBases = knowledgeBases,
            workEnvs = workEnvs,
            models = models,
            advancedProfiles = advancedProfiles,
            videoProfiles = videoProfiles,
            sandboxBackend = server.sandboxBackend,
            sandboxReady = server.sandboxReady,
            hasSandboxCap = server.hasCapability("sandbox"),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(StopTimeoutMillis),
        initialValue = GlobalConfigUiState(loaded = false),
    )


    // ---- 上下文压缩 ----
    // 预压缩比例（0 = 关闭，30..90）。
    fun onCompressPrecompactSelect(value: Int) = write { it.copy(compressPrecompactPercent = value) }

    fun onCompressTriggerSelect(value: Int) = write { it.copy(compressTriggerPercent = value) }

    fun onCompressKeepSelect(value: Int) = write { it.copy(compressKeepPercent = value) }

    fun onCompressRatioSelect(value: Int) = write { it.copy(compressRatio = value) }

    fun onCompressModelSelect(modelId: String) = write { it.copy(compressModelId = modelId) }

    // 全局默认聊天模型：只进 GLOBAL 种子，新建助手物化进 assistant.modelId。
    fun onChatModelSelect(modelId: String) = write { it.copy(chatModelId = modelId) }

    fun onDefaultAssistantSelect(assistantId: String) = write { it.copy(defaultAssistantId = assistantId) }

    fun onPresetSelect(presetId: String) = write { it.copy(presetId = presetId) }

    fun onRegexSelect(id: String) = write {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true))
    }

    fun onRegexClear() = write { it.copy(regexGroupIds = emptyList()) }

    fun onKnowledgeBaseSelect(id: String) = write { it.copy(knowledgeBaseId = id) }

    fun onWorkEnvSelect(id: String) = write { it.copy(workenvId = id) }

    fun onAdvancedImageSelect(id: String) = write { it.copy(advancedImageProfileId = id) }
    fun onVideoSelect(id: String) = write { it.copy(videoProfileId = id) }
    fun onImageModelSelect(id: String) = write { it.copy(imageModelId = id) }

    fun onSandboxModeChange(strict: Boolean) = write { it.copy(sandboxMode = if (strict) "strict" else "off") }
    fun onSandboxNetworkChange(allowNetwork: Boolean) = write {
        it.copy(sandboxNetwork = if (allowNetwork) "inherit" else "deny")
    }
    fun onAutoCheckpointsChange(enabled: Boolean) = write { it.copy(autoCheckpoints = enabled) }

    private fun write(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch { configRepository.updateGlobal(transform) }
    }
}

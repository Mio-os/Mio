package com.mine.mio.feature.globalconfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ActiveServerStatus
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.ConfigRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.Container
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.toggleGroupBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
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
    containerRepository: ContainerRepository,
    modelRepository: ModelRepository,
    videos: com.mine.mio.core.domain.repository.VideoProfileRepository,
    advanced: com.mine.mio.core.domain.repository.AdvancedImageProfileRepository,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val serverStateFlow: StateFlow<ActiveServerState> =
        serverNodes?.activeState ?: MutableStateFlow(ActiveServerState())

    private val showLinuxContainerFlow: Flow<Boolean> = serverStateFlow
        .map { it.hasCapability(CAP_LINUX_CONTAINER) }
        .distinctUntilChanged()
        .catch { e ->
            MineLog.w(TAG, "observe server state failed", e)
            emit(false)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val containersFlow: Flow<List<Container>> = showLinuxContainerFlow.flatMapLatest { show ->
        if (show) {
            containerRepository.containers
                .fallbackOnError("observe containers", emptyList())
                .onStart { emit(emptyList()) }
        } else {
            flowOf(emptyList())
        }
    }

    private fun <T> Flow<T>.fallbackOnError(label: String, fallback: T, notifyUser: Boolean = false): Flow<T> =
        catch { e ->
            MineLog.w(TAG, "$label failed", e)
            if (notifyUser) {
                _errors.tryEmit(formatGlobalConfigError(e, "加载全局配置失败"))
            }
            emit(fallback)
        }

    val uiState: StateFlow<GlobalConfigUiState> = combine(
        combine(
            configRepository.observeGlobal()
                .fallbackOnError("observe global config", SessionConfig(), notifyUser = true),
            assistantRepository.assistants
                .fallbackOnError("observe assistants", emptyList())
                .onStart { emit(emptyList()) },
            presetRepository.presets
                .fallbackOnError("observe presets", emptyList())
                .onStart { emit(emptyList()) },
            ::Triple,
        ),
        combine(
            regexRepository.groupsWithCount
                .map { groups -> groups.filter { it.ownerAssistantId == null } }
                .fallbackOnError("observe regex groups", emptyList())
                .onStart { emit(emptyList()) },
            knowledgeBaseRepository.knowledgeBases
                .fallbackOnError("observe knowledge bases", emptyList())
                .onStart { emit(emptyList()) },
            ::Pair,
        ),
        combine(
            containersFlow,
            modelRepository.models
                .fallbackOnError("observe models", emptyList())
                .onStart { emit(emptyList()) },
            ::Pair,
        ),
        combine(
            advanced.profiles
                .fallbackOnError("observe advanced image profiles", emptyList())
                .onStart { emit(emptyList()) },
            videos.profiles
                .fallbackOnError("observe video profiles", emptyList())
                .onStart { emit(emptyList()) },
            serverStateFlow
                .fallbackOnError(
                    "observe server state",
                    ActiveServerState(status = ActiveServerStatus.ERROR),
                ),
            ::Triple,
        ),
    ) { (config, assistants, presets), (regexScripts, knowledgeBases), (containers, models), (advancedProfiles, videoProfiles, server) ->
        val showLinuxContainer = server.hasCapability(CAP_LINUX_CONTAINER)
        GlobalConfigUiState(
            config = config,
            assistants = assistants,
            presets = presets,
            regexScripts = regexScripts,
            knowledgeBases = knowledgeBases,
            containers = if (showLinuxContainer) containers else emptyList(),
            models = models,
            advancedProfiles = advancedProfiles,
            videoProfiles = videoProfiles,
            sandboxBackend = server.sandboxBackend,
            sandboxReady = server.sandboxReady,
            hasSandboxCap = server.hasCapability("sandbox"),
            showLinuxContainer = showLinuxContainer,
        )
    }.catch { e ->
        MineLog.w(TAG, "combine global config state failed", e)
        _errors.tryEmit(formatGlobalConfigError(e, "加载全局配置失败"))
        emit(GlobalConfigUiState(loaded = true, showLinuxContainer = false))
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(StopTimeoutMillis),
        initialValue = GlobalConfigUiState(
            loaded = false,
            showLinuxContainer = serverStateFlow.value.hasCapability(CAP_LINUX_CONTAINER),
        ),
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

    fun onPresetSelect(presetId: String) =
        write { it.copy(presetId = presetId.trim().ifBlank { BUILTIN_PRESET_ID }) }

    fun onRegexSelect(id: String) = write {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(id, keepLast = true))
    }

    fun onRegexClear() = write { it.copy(regexGroupIds = emptyList()) }

    fun onKnowledgeBaseSelect(id: String) = write { it.copy(knowledgeBaseId = id) }

    fun onContainerSelect(id: String) = write { it.copy(containerId = id) }

    fun onAdvancedImageSelect(id: String) = write { it.copy(advancedImageProfileId = id) }
    fun onVideoSelect(id: String) = write { it.copy(videoProfileId = id) }
    fun onImageModelSelect(id: String) = write { it.copy(imageModelId = id) }

    fun onSandboxModeChange(strict: Boolean) = write { it.copy(sandboxMode = if (strict) "strict" else "off") }
    fun onSandboxNetworkChange(allowNetwork: Boolean) = write {
        it.copy(sandboxNetwork = if (allowNetwork) "inherit" else "deny")
    }
    fun onAutoCheckpointsChange(enabled: Boolean) = write { it.copy(autoCheckpoints = enabled) }

    private fun write(transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch {
            try {
                configRepository.updateGlobal(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "update global config failed", e)
                _errors.tryEmit(formatGlobalConfigError(e, "保存全局配置失败"))
            }
        }
    }

    private companion object {
        const val TAG = "GlobalConfigViewModel"
        const val CAP_LINUX_CONTAINER = "linux_container"
    }
}

internal fun formatGlobalConfigError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}

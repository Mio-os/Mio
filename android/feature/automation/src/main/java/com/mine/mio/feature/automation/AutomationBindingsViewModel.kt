package com.mine.mio.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.remote.ActiveServerState
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.KnowledgeBaseRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.ContainerRepository
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.reflect.KProperty1

class AutomationBindingsViewModel(
    private val automation: AutomationRepository,
    presets: PresetRepository,
    private val regexes: RegexGroupRepository,
    private val sessions: SessionRepository,
    knowledge: KnowledgeBaseRepository,
    models: ModelRepository,
    workspaces: ContainerRepository,
    videos: com.mine.mio.core.domain.repository.VideoProfileRepository,
    advanced: com.mine.mio.core.domain.repository.AdvancedImageProfileRepository,
    serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val _message = MutableStateFlow<AppSnackbarNotice?>(null)
    val message: StateFlow<AppSnackbarNotice?> = _message.asStateFlow()

    private val showLinuxContainerFlow: Flow<Boolean> = (serverNodes?.activeState ?: flowOf(ActiveServerState()))
        .map { it.hasCapability(CAP_LINUX_CONTAINER) }
        .distinctUntilChanged()
        .catch { e ->
            MineLog.w(TAG, "观察自动化绑定节点容器能力失败", e)
            emit(false)
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val workspacesFlow = showLinuxContainerFlow.flatMapLatest { show ->
        if (show) {
            workspaces.containers
                .onStart { emit(emptyList()) }
                .catch { e ->
                    MineLog.w(TAG, "加载自动化绑定容器列表失败", e)
                    emit(emptyList())
                }
        } else {
            flowOf(emptyList())
        }
    }

    private val presets = presets.presets
        .onStart { emit(emptyList()) }
        .catch { e ->
            MineLog.w(TAG, "加载自动化绑定预设列表失败", e)
            emit(emptyList())
        }
    private val resources = combine(
        knowledge.knowledgeBases
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w(TAG, "加载自动化绑定知识库列表失败", e)
                emit(emptyList())
            },
        models.models
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w(TAG, "加载自动化绑定模型列表失败", e)
                emit(emptyList())
            },
        workspacesFlow,
        advanced.profiles
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w(TAG, "加载自动化绑定高级生图配置失败", e)
                emit(emptyList())
            },
        videos.profiles
            .onStart { emit(emptyList()) }
            .catch { e ->
                MineLog.w(TAG, "加载自动化绑定视频配置失败", e)
                emit(emptyList())
            },
    ) {
        bases, candidates, environments, profiles, videoProfiles ->
        AutomationBindingResources(
            knowledge = bases,
            advancedProfiles = profiles,
            videoProfiles = videoProfiles,
            images = candidates.filter { it.type == ModelType.IMAGE },
            workspaces = environments,
            compressModels = candidates.chatSelectable(),
        )
    }

    internal fun state(id: String) = state(observe(id))

    internal fun state(task: Flow<AutomationTask?>) = combine(
        task.catch { e ->
            MineLog.w(TAG, "读取自动化绑定目标任务失败", e)
            emit(null)
        },
        presets,
        groups(task),
        resources,
        showLinuxContainerFlow,
    ) { currentTask, currentPresets, currentGroups, currentResources, showLinuxContainer ->
        AutomationBindingsUiState(
            task = currentTask,
            presets = currentPresets,
            groups = currentGroups,
            resources = if (showLinuxContainer) currentResources else currentResources.copy(workspaces = emptyList()),
            showLinuxContainer = showLinuxContainer,
        )
    }

    private fun observe(id: String) = automation.tasks
        .map { it.firstOrNull { task -> task.id == id } }
        .catch { e ->
            MineLog.w(TAG, "读取自动化任务绑定流失败: $id", e)
            emit(null)
        }
        .distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun groups(task: Flow<AutomationTask?>) = task
        .catch { e ->
            MineLog.w(TAG, "读取自动化分组关联任务失败", e)
            emit(null)
        }
        .map { it?.let { task -> task.anchorType to task.anchorId } }
        .distinctUntilChanged().flatMapLatest { anchor ->
            when (anchor?.first) {
                "SESSION" -> sessions.observeById(anchor.second)
                    .map { it?.assistantId?.takeIf { id -> id.isNotBlank() } }
                    .onStart { emit(null) }
                    .catch { e ->
                        MineLog.w(TAG, "读取自动化绑定会话助手失败: ${anchor.second}", e)
                        emit(null)
                    }
                else -> flowOf(null)
            }
        }.distinctUntilChanged().flatMapLatest { assistantId ->
            regexes.groupsWithCount
                .map { groups ->
                    AutomationBindingGroups(groups.filter { it.ownerAssistantId == null || it.ownerAssistantId == assistantId })
                }
                .onStart { emit(AutomationBindingGroups()) }
                .catch { e ->
                    MineLog.w(TAG, "读取自动化绑定正则分组失败", e)
                    emit(AutomationBindingGroups())
                }
        }

    fun write(id: String, field: KProperty1<SessionConfig, *>, transform: ((SessionConfig) -> SessionConfig)? = null) {
        viewModelScope.launch {
            try {
                automation.updateBinding(id, field, transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "更新自动化绑定失败: $id/${field.name}", e)
                val detail = e.message?.trim().orEmpty()
                val text = if (detail.isEmpty()) "更新绑定失败，请重试" else "更新绑定失败：$detail"
                _message.value = AppSnackbarNotice(text, AppSnackbarType.Error)
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    private companion object {
        const val TAG = "AutomationBindingsVM"
        const val CAP_LINUX_CONTAINER = "linux_container"
    }
}

package com.mine.mio.feature.automation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.automation.applyExecutionChange
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.AutomationScopeResult
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.AutomationKind
import com.mine.mio.core.model.AutomationTarget
import com.mine.mio.core.model.AutomationTask
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.chatSelectable
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 任务详情页 = 配置页（2026-11-10 收口）：本 VM 供详情页与工具页一站式读写全轴——
// 执行类型 / 范围（含目标）/ 模型 / 预设 / 工具 / 触发器 / 启停，各写入口按字段拆开互不覆盖。
// 不持有「运行/删除」入口：启用即交给调度器生命周期，删除归列表页三点菜单。
@OptIn(ExperimentalCoroutinesApi::class)
class AutomationTaskViewModel(
    private val repo: AutomationRepository,
    assistantRepo: AssistantRepository,
    modelRepo: ModelRepository,
    presetRepo: PresetRepository,
    private val sessions: SessionRepository,
) : ViewModel() {

    private val taskId = MutableStateFlow<String?>(null)
    private val updateMutex = Mutex()
    private val _message = MutableStateFlow<AppSnackbarNotice?>(null)
    val message: StateFlow<AppSnackbarNotice?> = _message.asStateFlow()

    val task: StateFlow<AutomationTask?> = taskId
        .flatMapLatest { id ->
            if (id == null) flowOf(null)
            else repo.tasks
                .map { list -> list.firstOrNull { it.id == id } }
                .catch { e ->
                    MineLog.w(TAG, "读取自动化任务详情失败: $id", e)
                    _message.value = AppSnackbarNotice(formatFailure("加载任务失败", e), AppSnackbarType.Error)
                    emit(null)
                }
        }
        .catch { e ->
            MineLog.w(TAG, "自动化任务详情流异常", e)
            emit(null)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // 模型候选（初值取快照，消灭首帧空清单——聊天页同口径）
    val models: StateFlow<List<ModelInfo>> = modelRepo.models
        .map { it.chatSelectable() }
        .catch { e ->
            MineLog.w(TAG, "加载自动化详情模型候选失败", e)
            emit(modelRepo.modelsSnapshot().chatSelectable())
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            modelRepo.modelsSnapshot().chatSelectable(),
        )

    // 预设候选
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .catch { e ->
            MineLog.w(TAG, "加载自动化详情预设候选失败", e)
            emit(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 范围卡由目标 ID 回读所属助手，用助手库回显名称和头像。
    val assistants: StateFlow<List<Assistant>> = assistantRepo.assistants
        .catch { e ->
            MineLog.w(TAG, "加载自动化详情助手候选失败", e)
            emit(assistantRepo.assistantsSnapshot())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), assistantRepo.assistantsSnapshot())

    internal fun observeSession(id: String) = sessions.observeById(id).catch { e ->
        MineLog.w(TAG, "读取自动化详情关联会话失败: $id", e)
        emit(null)
    }

    internal suspend fun setScope(target: AutomationTarget): AutomationScopeResult {
        val id = taskId.value ?: return AutomationScopeResult.MISSING_TASK
        if (task.value?.kind == AutomationKind.SYSTEM) return AutomationScopeResult.MISSING_TASK
        return updateMutex.withLock {
            try {
                repo.setScope(id, target)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                MineLog.w(TAG, "更新任务范围失败: $id", err)
                throw err
            }
        }
    }

    internal fun setGlobalScope() {
        viewModelScope.launch {
            try {
                setScope(AutomationTarget.All)
            } catch (err: CancellationException) {
                throw err
            } catch (err: Exception) {
                _message.value = AppSnackbarNotice(formatFailure("更新任务范围失败", err), AppSnackbarType.Error)
            }
        }
    }

    fun load(id: String) {
        taskId.value = id
    }

    fun consumeMessage() {
        _message.value = null
    }

    internal fun saveTrigger(form: TriggerFormState, kind: TriggerKind) = update { task ->
        val replacement = buildTriggers(form).triggers.firstOrNull { it.kind() == kind }
        val triggers = task.triggers.toMutableList()
        val index = triggers.indexOfFirst { it.kind() == kind }
        triggers.removeAll { it.kind() == kind }
        if (replacement != null) triggers.add(if (index < 0) triggers.size else index, replacement)
        task.copy(triggers = triggers, nextFireAt = task.nextFireAt.takeIf { task.triggers == triggers })
    }

    fun setTitle(title: String) = update { it.copy(title = title) }

    // 工具组开关（工具页七分区回调）：开 = 追加去重，关 = 移除
    fun toggleToolGroup(groupId: String, enabled: Boolean) = update {
        it.copy(
            toolGroups = if (enabled) (it.toolGroups + groupId).distinct() else it.toolGroups - groupId,
        )
    }

    internal fun saveConfig(change: (AutomationTask) -> AutomationTask) =
        update { it.applyExecutionChange(change) }

    private fun update(block: (AutomationTask) -> AutomationTask) {
        val id = taskId.value ?: return
        if (task.value?.kind == AutomationKind.SYSTEM) return
        viewModelScope.launch {
            updateMutex.withLock {
                try {
                    repo.updateTask(id, block)
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    MineLog.w(TAG, "更新自动化任务失败: $id", err)
                    _message.value = AppSnackbarNotice(formatFailure("更新任务失败", err), AppSnackbarType.Error)
                }
            }
        }
    }

    private fun formatFailure(prefix: String, error: Throwable): String {
        val detail = error.message?.trim().orEmpty()
        return if (detail.isEmpty()) "$prefix，请重试" else "$prefix：$detail"
    }

    private companion object {
        const val TAG = "AutomationTaskVM"
    }
}

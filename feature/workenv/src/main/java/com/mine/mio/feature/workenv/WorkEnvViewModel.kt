package com.mine.mio.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.WorkEnvFileRepository
import com.mine.mio.core.domain.repository.WorkEnvRepository
import com.mine.mio.core.model.WorkEnvStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 新建/删除弹窗的瞬时状态（不进列表流）。
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
)

// 工作环境列表页 ViewModel：列表 × 体量快照合并出摘要，弹窗态独立持有。
// stats 异步逐条补（列表先出、进程内缓存、refreshStats 定点刷新）。
@OptIn(ExperimentalCoroutinesApi::class)   // flatMapLatest 实验 API（行为已稳定，仅标注消警）
class WorkEnvViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    // 进程内体量缓存（envId → stats）。
    private val statsCache = mutableMapOf<String, WorkEnvStats>()

    // 已算完的体量（只含本次进程内算过的）。
    private val loadedStats = MutableStateFlow<Map<String, WorkEnvStats>>(emptyMap())

    // 已发起的统计（防同一区重复并发）。
    private val requested = mutableSetOf<String>()

    // 工作区列表 → 摘要（null = 首包尚未返回，用于首帧骨架占位）。
    private val summaries: StateFlow<List<WorkEnvSummary>?> = workEnvRepo.workEnvs.flatMapLatest { envs ->
        if (envs.isEmpty()) {
            flowOf(emptyList())
        } else {
            // 先按缓存/未算状态发射，避免首屏等待
            combine(flowOf(envs), loadedStats) { list, stats ->
                list.map { env ->
                    val cached = stats[env.id] ?: statsCache[env.id]
                    WorkEnvSummary(env, cached ?: WorkEnvStats(0, 0L), statsLoaded = cached != null)
                }
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        // 列表每次变化：给未算过的区各起一个 IO 统计任务（不阻塞发射）
        viewModelScope.launch {
            workEnvRepo.workEnvs.collect { envs ->
                envs.forEach { env ->
                    if (env.id in requested || statsCache.containsKey(env.id)) return@forEach
                    requested += env.id
                    viewModelScope.launch {
                        val stats = runCatching { fileRepo.stats(env.id) }.getOrNull()
                        if (stats != null) {
                            statsCache[env.id] = stats
                            loadedStats.update { it + (env.id to stats) }
                        } else {
                            // 失败也标记为已请求，等 refreshStats 再试（避免疯狂重试）
                            requested -= env.id
                        }
                    }
                }
            }
        }
    }

    val uiState: StateFlow<WorkEnvUiState> = combine(summaries, dialog) { list, d ->
        WorkEnvUiState(
            summaries = list.orEmpty(),
            loaded = list != null,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkEnvUiState(loaded = false))

    // 定点刷新单个区的体量（文件增删后调用）。
    fun refreshStats(envId: String) {
        statsCache.remove(envId)
        requested -= envId
        viewModelScope.launch {
            val stats = runCatching { fileRepo.stats(envId) }.getOrNull() ?: return@launch
            requested += envId
            statsCache[envId] = stats
            loadedStats.update { it + (envId to stats) }
        }
    }

    fun onCreateClick() {
        dialog.value = DialogState(showCreate = true)
    }

    fun onCreateNameChange(name: String) {
        dialog.value = dialog.value.copy(createName = name)
    }

    fun onDialogDismiss() {
        dialog.value = DialogState()
    }

    // 确认创建：id = UUID（仓库内铸），默认名 = 用户输入。
    fun onCreateConfirm() {
        val name = dialog.value.createName.trim()
        if (name.isEmpty()) return
        dialog.value = DialogState()
        viewModelScope.launch { workEnvRepo.create(name) }
    }

    fun onDeleteRequest(summary: WorkEnvSummary) {
        dialog.value = DialogState(deleteTarget = summary)
    }

    fun onDeleteConfirm() {
        val target = dialog.value.deleteTarget ?: return
        dialog.value = DialogState()
        statsCache.remove(target.workEnv.id)
        viewModelScope.launch { workEnvRepo.delete(target.workEnv.id) }
    }
}

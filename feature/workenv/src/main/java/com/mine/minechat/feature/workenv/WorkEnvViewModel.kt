package com.mine.minechat.feature.workenv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorkEnvFileRepository
import com.mine.minechat.core.domain.repository.WorkEnvRepository
import com.mine.minechat.core.model.WorkEnvStats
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

/** 新建/删除弹窗的瞬时状态（不进列表流）。 */
private data class DialogState(
    val showCreate: Boolean = false,
    val createName: String = "",
    val deleteTarget: WorkEnvSummary? = null,
)

/**
 * 工作环境列表页 ViewModel：工作区列表 × 逐项体量快照合并出摘要，弹窗态独立持有
 * （照 KnowledgeBaseViewModel flatMapLatest 先例）。
 *
 * **体量统计异步补丁（2026-10-26 用户令 A）**：早先 `combine(envs.map { flow { emit(env to stats(env.id)) } })`
 * 必须等**每个**工作区的 stats 都算完才首次发射 ⇒ 5000+ 文件的区要几百毫秒，期间列表**一个气泡都没有**
 * （stats 本身在 `Dispatchers.IO`，不卡主线程，但首屏空着）。现在：
 *  1. 列表**立刻**发射（`statsLoaded = false`，卡片副题显「统计中…」）⇒ 气泡秒出；
 *  2. 每个区各自 `launch` 算 stats，算完只更新该条（`WorkEnvSummary.copy(stats=…, statsLoaded=true)`）；
 *  3. 结果进**进程内缓存** `statsCache`（key = envId）：列表流因 Room 重发射/返回页面时不重算整棵树。
 * 文件增删（导入/删除/保存）后由 [refreshStats] 定点刷新单个区。
 */
@OptIn(ExperimentalCoroutinesApi::class)   // flatMapLatest 实验 API（行为已稳定，仅标注消警）
class WorkEnvViewModel(
    private val workEnvRepo: WorkEnvRepository,
    private val fileRepo: WorkEnvFileRepository,
) : ViewModel() {

    private val dialog = MutableStateFlow(DialogState())

    /** 进程内体量缓存（envId → stats）：避免每次列表重发射都重走整棵文件树。 */
    private val statsCache = mutableMapOf<String, WorkEnvStats>()

    /** 已算完的体量（只含本次进程内算过的；未命中 = 未算）。 */
    private val loadedStats = MutableStateFlow<Map<String, WorkEnvStats>>(emptyMap())

    /** 已发起的统计（防同一区重复并发）。 */
    private val requested = mutableSetOf<String>()

    /** 工作区列表 → 摘要（先出壳，stats 逐条补丁）。 */
    private val summaries: StateFlow<List<WorkEnvSummary>> = workEnvRepo.workEnvs.flatMapLatest { envs ->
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
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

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
            summaries = list,
            showCreateDialog = d.showCreate,
            createName = d.createName,
            deleteTarget = d.deleteTarget,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkEnvUiState())

    /** 定点刷新单个区的体量（文件增删后调用；缓存同步失效）。 */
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

    /** 确认创建：id = UUID（仓库内铸，方案 D9），默认名 = 用户输入。 */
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

package com.mine.mio.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.remote.ServerNodesController
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// 助手角色卡字段编辑 VM（角色卡 / 备用开场白子页共用）：setter 即改即串行落库，最新态防乱序覆盖，退出安全刷尾。
class AssistantEditViewModel(
    private val assistantRepo: AssistantRepository,
    private val flushDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val serverNodes: ServerNodesController? = null,
) : ViewModel() {

    private val boundNodeId: String? = serverNodes?.activeState?.value?.activeNodeId
    private fun isBoundNodeActive(): Boolean =
        boundNodeId == null || serverNodes?.activeState?.value?.activeNodeId == boundNodeId

    private val _assistant = MutableStateFlow<Assistant?>(null)
    val assistant: StateFlow<Assistant?> = _assistant.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val stateLock = Any()
    private val saveMutex = Mutex()
    private var editRevision = 0L
    private var persistedRevision = 0L
    private var pendingSave: Assistant? = null
    private var flushing = false
    private var loadJob: kotlinx.coroutines.Job? = null

    private fun hasUnsavedLocked(): Boolean =
        flushing || pendingSave != null || editRevision > persistedRevision

    fun load(assistantId: String) {
        if (!isBoundNodeActive()) return
        val startRevision = synchronized(stateLock) {
            if (hasUnsavedLocked()) return
            editRevision
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!isBoundNodeActive()) return@launch
            try {
                val loaded = assistantRepo.getById(assistantId)
                if (!isBoundNodeActive()) return@launch
                val canApply = synchronized(stateLock) {
                    !hasUnsavedLocked() && editRevision == startRevision
                }
                if (canApply) {
                    _assistant.value = loaded
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w(TAG, "load assistant failed: id=$assistantId", e)
                if (isBoundNodeActive()) {
                    _errors.tryEmit(formatAssistantError(e, "加载助手失败"))
                }
            }
        }
    }

    // 首帧兜底：详情页快照随路由送入、组合期一次种进（幂等）——转场首帧即终态；
    // load() 到场时仅在无在途/未落库编辑且修订号未推进时以库真值接管。
    fun seed(assistant: Assistant) {
        if (_assistant.value != null) return
        _assistant.value = assistant
    }

    private fun update(transform: (Assistant) -> Assistant) {
        val current = _assistant.value ?: return
        val updated = transform(current)
        if (updated == current) return
        _assistant.value = updated
        val shouldLaunch = synchronized(stateLock) {
            editRevision += 1
            pendingSave = updated
            if (flushing) {
                false
            } else {
                flushing = true
                true
            }
        }
        if (shouldLaunch) {
            viewModelScope.launch { flushPending() }
        }
    }

    private suspend fun flushPending() {
        try {
            saveMutex.withLock {
                while (true) {
                    val snapshot = synchronized(stateLock) {
                        val next = pendingSave
                        if (next != null) {
                            pendingSave = null
                            next to editRevision
                        } else {
                            flushing = false
                            null
                        }
                    } ?: break
                    val (toSave, revision) = snapshot
                    if (!isBoundNodeActive()) {
                        synchronized(stateLock) { flushing = false }
                        break
                    }
                    try {
                        assistantRepo.upsert(toSave)
                        synchronized(stateLock) {
                            if (revision > persistedRevision) {
                                persistedRevision = revision
                            }
                        }
                    } catch (e: CancellationException) {
                        synchronized(stateLock) {
                            if (pendingSave == null) {
                                pendingSave = _assistant.value ?: toSave
                            }
                        }
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "save assistant failed: id=${toSave.id}", e)
                        if (isBoundNodeActive()) {
                            _errors.tryEmit(formatAssistantError(e, "保存助手失败"))
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            synchronized(stateLock) { flushing = false }
            throw e
        }
    }

    override fun onCleared() {
        val unsaved = synchronized(stateLock) {
            val latest = if (editRevision > persistedRevision) pendingSave ?: _assistant.value else null
            pendingSave = null
            latest
        }
        super.onCleared()
        if (unsaved != null && isBoundNodeActive()) {
            CoroutineScope(SupervisorJob() + flushDispatcher).launch {
                saveMutex.withLock {
                    if (!isBoundNodeActive()) return@withLock
                    try {
                        assistantRepo.upsert(unsaved)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MineLog.w(TAG, "flush assistant on clear failed: id=${unsaved.id}", e)
                    }
                }
            }
        }
    }

    fun onNameChange(value: String) = update { it.copy(name = value) }
    fun onAvatarChange(value: String) = update { it.copy(avatar = value) }

    // ---- 角色卡字段 ----
    fun onDescriptionChange(value: String) = update { it.copy(description = value) }
    fun onPersonalityChange(value: String) = update { it.copy(personality = value) }
    fun onScenarioChange(value: String) = update { it.copy(scenario = value) }
    fun onFirstMessageChange(value: String) = update { it.copy(firstMessage = value) }
    fun onMesExamplesChange(value: String) = update { it.copy(mesExamples = value) }

    // 备用开场白：按序号改单条。
    fun onAlternateGreetingChange(index: Int, value: String) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.toMutableList().also { list -> list[index] = value })
        } else {
            it
        }
    }

    // 备用开场白：追加一条空卡片。
    fun onAddAlternateGreeting() = update { it.copy(alternateGreetings = it.alternateGreetings + "") }

    // 备用开场白：删除指定序号。
    fun onDeleteAlternateGreeting(index: Int) = update {
        if (index < it.alternateGreetings.size) {
            it.copy(alternateGreetings = it.alternateGreetings.filterIndexed { i, _ -> i != index })
        } else {
            it
        }
    }

    private companion object {
        const val TAG = "AssistantEditViewModel"
    }
}

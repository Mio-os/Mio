package com.mine.mio.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.generation.VideoGenerationService
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.VideoProfileRepository
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

private const val ActiveVideoTaskKey = "video.activeTask"
private val ActiveVideoPhases = setOf(
    VideoPhase.PENDING,
    VideoPhase.SUBMITTING,
    VideoPhase.QUEUED,
    VideoPhase.RUNNING,
    VideoPhase.DOWNLOADING,
)
private val FailedVideoPhases = setOf(
    VideoPhase.FAILED,
    VideoPhase.CANCELLED,
    VideoPhase.EXPIRED,
    VideoPhase.PAUSED,
    VideoPhase.UNKNOWN,
)

class VideoCreationModel(
    val service: VideoGenerationService,
    profiles: VideoProfileRepository,
    private val saved: SavedStateHandle,
    private val activeNodeId: StateFlow<String> = MutableStateFlow(com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID),
) : ViewModel() {
    private val boundNodeId: String = activeNodeId.value
    private val promptKey: String = scopedSavedKey("video.prompt", boundNodeId)
    private val profileKey: String = scopedSavedKey("video.profile", boundNodeId)
    private val activeTaskKey: String = scopedSavedKey(ActiveVideoTaskKey, boundNodeId)

    val sources = profiles.profiles.catch { e ->
        MineLog.w(TAG, "加载视频配置列表失败", e)
        emit(emptyList())
    }
    val prompt = saved.getStateFlow(promptKey, "")
    val source = saved.getStateFlow(profileKey, "")
    val fields = MutableStateFlow<Map<String, String>>(emptyMap())
    val busy = MutableStateFlow(false)
    val feedback = MutableStateFlow<CreationFeedback?>(null)

    private var submitting = false
    private var activeRunning = false
    private var trackedTaskId: String? = (saved.get<Any?>(activeTaskKey) as? String)?.takeIf { it.isNotBlank() }
    private val cleaning = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            service.tasks
                .catch { e ->
                    MineLog.w(TAG, "监听视频任务流失败", e)
                    if (activeNodeId.value == boundNodeId) {
                        activeRunning = false
                        refreshBusy()
                        if (trackedTaskId != null) {
                            clearTracked()
                            feedback.value = CreationFeedback.Failure("视频任务状态监听中断")
                        }
                    }
                }
                .collect { all ->
                    if (activeNodeId.value == boundNodeId) onTasksChanged(all)
                }
        }
    }

    fun edit(text: String) { saved[promptKey] = text }
    fun editField(key: String, value: String) { fields.value = fields.value + (key to value) }
    fun select(id: String) { fields.value = emptyMap(); saved[profileKey] = id }

    fun submit() {
        if (busy.value || activeNodeId.value != boundNodeId) return
        submitting = true
        refreshBusy()
        val id = source.value
        val text = prompt.value
        val values = fields.value
        val operation = UUID.randomUUID().toString()
        feedback.value = null
        viewModelScope.launch {
            try {
                val graph = service.workflow(id)
                if (activeNodeId.value != boundNodeId) return@launch
                val task = if (graph == null) service.submit(id, text, "library", operation)
                else service.submitBound(id, text, "library", operation, graph.formArguments(text, values))
                if (activeNodeId.value == boundNodeId) {
                    trackedTaskId = task.id
                    saved[activeTaskKey] = task.id
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: IllegalArgumentException) {
                if (activeNodeId.value == boundNodeId) {
                    feedback.value = CreationFeedback.Failure(e.message.orEmpty())
                }
            } catch (e: Exception) {
                MineLog.w(TAG, "提交视频任务失败: $id", e)
                if (activeNodeId.value == boundNodeId) {
                    feedback.value = CreationFeedback.Failure("无法提交视频任务")
                }
            } finally {
                submitting = false
                refreshBusy()
            }
        }
    }

    private fun onTasksChanged(all: List<VideoTask>) {
        val libraryTasks = all.filter { it.owner == "library" }
        val active = libraryTasks.firstOrNull { it.id == trackedTaskId && it.phase in ActiveVideoPhases }
            ?: libraryTasks.firstOrNull { it.phase in ActiveVideoPhases }
        if (active != null) {
            trackedTaskId = active.id
            saved[activeTaskKey] = active.id
            activeRunning = true
            refreshBusy()
            feedback.value = CreationFeedback.Progress(active.phase.label)
        } else {
            activeRunning = false
            refreshBusy()
            val id = trackedTaskId
            val tracked = id?.let { target -> libraryTasks.firstOrNull { it.id == target } }
            if (tracked != null) {
                when {
                    tracked.phase == VideoPhase.DONE -> {
                        feedback.value = CreationFeedback.Saved
                        clearTracked()
                    }
                    tracked.phase in FailedVideoPhases -> {
                        feedback.value = CreationFeedback.Failure(tracked.failureMessage())
                        clearTracked()
                    }
                }
            } else if (id != null && !submitting) {
                clearTracked()
                if (feedback.value is CreationFeedback.Progress) {
                    feedback.value = null
                }
            }
        }
        val dead = libraryTasks.filter { it.phase in FailedVideoPhases }
        if (dead.isNotEmpty()) {
            if (active == null && feedback.value !is CreationFeedback.Failure) {
                dead.maxByOrNull { it.updated }?.let {
                    feedback.value = CreationFeedback.Failure(it.failureMessage())
                }
            }
            for (task in dead) {
                if (cleaning.add(task.id)) {
                    viewModelScope.launch {
                        try {
                            if (activeNodeId.value == boundNodeId) {
                                service.removeWork(task.id)
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (e: Exception) {
                            MineLog.w(TAG, "自动清理失败视频任务失败: ${task.id}", e)
                        } finally {
                            cleaning.remove(task.id)
                        }
                    }
                }
            }
        }
    }

    private fun refreshBusy() {
        busy.value = submitting || activeRunning
    }

    private fun clearTracked() {
        trackedTaskId = null
        saved.remove<String>(activeTaskKey)
    }

    private fun VideoTask.failureMessage(): String = detail.ifBlank { phase.label }

    private companion object {
        const val TAG = "VideoCreationModel"

        fun scopedSavedKey(base: String, nodeId: String): String =
            if (nodeId == com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID || nodeId.isBlank()) base
            else "$base:$nodeId"
    }
}

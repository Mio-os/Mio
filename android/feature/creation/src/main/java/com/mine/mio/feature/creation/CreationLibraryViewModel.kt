package com.mine.mio.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.ComfyImageJobs
import com.mine.mio.core.domain.generation.ImageConfigurationError
import com.mine.mio.core.domain.generation.ImageJob
import com.mine.mio.core.domain.generation.SimpleImageGenerationService
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationOrigin
import com.mine.mio.core.model.generation.ImageCreationSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val PromptKey = "creation.prompt"
private const val SourceModeKey = "creation.sourceMode"
private const val SourceIdKey = "creation.sourceId"
private val ComfyTerminalStates = setOf("已保存", "失败", "已暂停")

class CreationLibraryViewModel(
    models: ModelRepository,
    profiles: AdvancedImageProfileRepository,
    private val simple: SimpleImageGenerationService,
    private val advanced: AdvancedImageGenerationService,
    private val media: MediaRepository,
    private val saved: SavedStateHandle,
    private val imageJobs: ComfyImageJobs? = null,
    private val activeNodeId: StateFlow<String> = MutableStateFlow(com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID),
) : ViewModel() {
    private val boundNodeId: String = activeNodeId.value
    private val promptKey: String = scopedSavedKey(PromptKey, boundNodeId)
    private val sourceModeKey: String = scopedSavedKey(SourceModeKey, boundNodeId)
    private val sourceIdKey: String = scopedSavedKey(SourceIdKey, boundNodeId)

    private val current = MutableStateFlow(CreationLibraryUiState(
        prompt = (saved.get<Any?>(promptKey) as? String).orEmpty(),
        selection = restoreSelection(saved, sourceModeKey, sourceIdKey),
    ))
    val state = current.asStateFlow()

    private var trackedImageJobId: String? = null
    private var imageJobsCollector: Job? = null

    init {
        viewModelScope.launch {
            models.models
                .catch { e ->
                    MineLog.w(TAG, "加载生图模型列表失败", e)
                    emit(emptyList())
                }
                .collect { rows ->
                    if (activeNodeId.value != boundNodeId) return@collect
                    val options = rows.filter { it.type == ModelType.IMAGE }.associate { it.id to it.displayName }
                    current.update { it.copy(models = options) }
                }
        }
        viewModelScope.launch {
            profiles.profiles
                .catch { e ->
                    MineLog.w(TAG, "加载高级生图配置失败", e)
                    emit(emptyList())
                }
                .collect { rows ->
                    if (activeNodeId.value != boundNodeId) return@collect
                    val options = rows.associate { it.id to it.name }
                    current.update { it.copy(profiles = options, workflows = rows.mapNotNull { p -> p.workflow?.let { p.id to it } }.toMap()) }
                }
        }
        viewModelScope.launch {
            media.images()
                .catch { e ->
                    MineLog.w(TAG, "加载创作库作品列表失败", e)
                    emit(emptyList())
                }
                .collect { entries ->
                    if (activeNodeId.value != boundNodeId) return@collect
                    val works = entries.filter { it.creation != null }
                    current.update { it.copy(works = works, worksLoaded = true) }
                }
        }
        imageJobs?.let(::observeImageJobs)
    }

    private fun observeImageJobs(jobs: ComfyImageJobs) {
        if (imageJobsCollector?.isActive == true) return
        imageJobsCollector?.cancel()
        imageJobsCollector = viewModelScope.launch {
            jobs.jobs
                .catch { e ->
                    MineLog.w(TAG, "监听生图任务流失败", e)
                    if (trackedImageJobId != null && activeNodeId.value == boundNodeId) {
                        trackedImageJobId = null
                        current.update {
                            it.copy(busy = false, feedback = CreationFeedback.Failure("任务状态监听中断"))
                        }
                    }
                }
                .collect { all ->
                    if (activeNodeId.value != boundNodeId) return@collect
                    val libraryJobs = all.filter { it.owner == "library" }
                    val active = libraryJobs.firstOrNull { it.id == trackedImageJobId && it.state !in ComfyTerminalStates }
                        ?: libraryJobs.firstOrNull { it.state !in ComfyTerminalStates }
                    if (active != null) {
                        trackedImageJobId = active.id
                        current.update { it.copy(busy = true, feedback = CreationFeedback.Progress(active.state)) }
                    } else {
                        val trackedId = trackedImageJobId
                        val tracked = trackedId?.let { id -> libraryJobs.firstOrNull { it.id == id } }
                        if (tracked != null) {
                            trackedImageJobId = null
                            current.update { it.copy(busy = false, feedback = terminalFeedback(tracked)) }
                        } else if (trackedId != null) {
                            trackedImageJobId = null
                            current.update {
                                it.copy(
                                    busy = false,
                                    feedback = it.feedback.takeUnless { fb -> fb is CreationFeedback.Progress },
                                )
                            }
                        }
                    }
                }
        }
    }

    fun editPrompt(prompt: String) {
        saved[promptKey] = prompt
        current.update { it.copy(prompt = prompt) }
    }

    fun selectSource(source: CreationSourceRef) {
        saved[sourceModeKey] = source.mode.name
        saved[sourceIdKey] = source.id
        current.update { it.copy(selection = source, fields = emptyMap()) }
    }

    fun editField(key: String, value: String) { current.update { it.copy(fields = it.fields + (key to value)) } }

    fun generate() {
        if (activeNodeId.value != boundNodeId) return
        val draft = current.value
        if (!draft.canGenerate || !current.compareAndSet(draft, draft.copy(busy = true, feedback = null))) return
        val source = requireNotNull(draft.selection)
        val work = ImageCreationSource(source.mode, source.id, ImageCreationOrigin.LIBRARY, draft.prompt.trim())
        viewModelScope.launch {
            val feedback = try {
                val graph = draft.workflow
                if (graph != null) {
                    val jobs = requireNotNull(imageJobs)
                    observeImageJobs(jobs)
                    if (activeNodeId.value != boundNodeId) {
                        current.update { it.copy(busy = false) }
                        return@launch
                    }
                    val job = jobs.submit(work, graph.formArguments(work.prompt, draft.fields), "library", java.util.UUID.randomUUID().toString())
                    if (activeNodeId.value != boundNodeId) {
                        current.update { it.copy(busy = false) }
                        return@launch
                    }
                    if (job.state in ComfyTerminalStates) {
                        trackedImageJobId = null
                        current.update { it.copy(busy = false, feedback = terminalFeedback(job)) }
                    } else {
                        trackedImageJobId = job.id
                        current.update { it.copy(busy = true, feedback = CreationFeedback.Progress(job.state)) }
                    }
                    return@launch
                }
                when (source.mode) {
                    ImageCreationMode.SIMPLE -> simple.generate(source.id, work.prompt) {
                        if (activeNodeId.value == boundNodeId) media.publishCreation(it, work)
                    }
                    ImageCreationMode.ADVANCED -> advanced.generate(source.id, work.prompt, null) {
                        if (activeNodeId.value == boundNodeId) media.publishCreation(it, work)
                    }
                }
                CreationFeedback.Saved
            } catch (cancel: CancellationException) {
                current.update { it.copy(busy = false) }
                throw cancel
            } catch (error: ImageConfigurationError) {
                CreationFeedback.Failure(error.message)
            } catch (e: IllegalArgumentException) {
                CreationFeedback.Failure(e.message)
            } catch (e: Exception) {
                MineLog.w(TAG, "创作库生图失败: ${source.mode}/${source.id}", e)
                CreationFeedback.Failure()
            }
            if (activeNodeId.value == boundNodeId) {
                current.update { it.copy(busy = false, feedback = feedback) }
            } else {
                current.update { it.copy(busy = false) }
            }
        }
    }

    private fun terminalFeedback(job: ImageJob): CreationFeedback =
        if (job.state == "已保存") CreationFeedback.Saved
        else CreationFeedback.Failure(job.detail.ifBlank { job.state })

    private companion object {
        const val TAG = "CreationLibraryVM"

        fun scopedSavedKey(base: String, nodeId: String): String =
            if (nodeId == com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID || nodeId.isBlank()) base
            else "$base:$nodeId"

        fun restoreSelection(
            saved: SavedStateHandle,
            modeKey: String = SourceModeKey,
            idKey: String = SourceIdKey,
        ): CreationSourceRef? {
            val rawMode = saved.get<Any?>(modeKey) as? String ?: return null
            val mode = ImageCreationMode.entries.firstOrNull { it.name == rawMode }
            val id = (saved.get<Any?>(idKey) as? String)?.takeIf { it.isNotBlank() }
            if (mode == null || id == null) {
                MineLog.w(TAG, "忽略损坏的创作来源恢复态: mode=$rawMode, id=$id")
                return null
            }
            return CreationSourceRef(mode, id)
        }
    }
}

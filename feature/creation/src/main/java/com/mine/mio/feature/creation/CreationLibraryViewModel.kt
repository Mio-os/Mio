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
) : ViewModel() {
    private val current = MutableStateFlow(CreationLibraryUiState(
        prompt = (saved.get<Any?>(PromptKey) as? String).orEmpty(),
        selection = restoreSelection(saved),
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
                    if (trackedImageJobId != null) {
                        trackedImageJobId = null
                        current.update {
                            it.copy(busy = false, feedback = CreationFeedback.Failure("任务状态监听中断"))
                        }
                    }
                }
                .collect { all ->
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
        saved[PromptKey] = prompt
        current.update { it.copy(prompt = prompt) }
    }

    fun selectSource(source: CreationSourceRef) {
        saved[SourceModeKey] = source.mode.name
        saved[SourceIdKey] = source.id
        current.update { it.copy(selection = source, fields = emptyMap()) }
    }

    fun editField(key: String, value: String) { current.update { it.copy(fields = it.fields + (key to value)) } }

    fun generate() {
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
                    val job = jobs.submit(work, graph.formArguments(work.prompt, draft.fields), "library", java.util.UUID.randomUUID().toString())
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
                    ImageCreationMode.SIMPLE -> simple.generate(source.id, work.prompt) { media.publishCreation(it, work) }
                    ImageCreationMode.ADVANCED -> advanced.generate(source.id, work.prompt, null) { media.publishCreation(it, work) }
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
            current.update { it.copy(busy = false, feedback = feedback) }
        }
    }

    private fun terminalFeedback(job: ImageJob): CreationFeedback =
        if (job.state == "已保存") CreationFeedback.Saved
        else CreationFeedback.Failure(job.detail.ifBlank { job.state })

    private companion object {
        const val TAG = "CreationLibraryVM"

        fun restoreSelection(saved: SavedStateHandle): CreationSourceRef? {
            val rawMode = saved.get<Any?>(SourceModeKey) as? String ?: return null
            val mode = ImageCreationMode.entries.firstOrNull { it.name == rawMode }
            val id = (saved.get<Any?>(SourceIdKey) as? String)?.takeIf { it.isNotBlank() }
            if (mode == null || id == null) {
                MineLog.w(TAG, "忽略损坏的创作来源恢复态: mode=$rawMode, id=$id")
                return null
            }
            return CreationSourceRef(mode, id)
        }
    }
}

package com.mine.minechat.feature.creation

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.domain.generation.SimpleImageGenerationService
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.generation.ImageCreationMode
import com.mine.minechat.core.model.generation.ImageCreationOrigin
import com.mine.minechat.core.model.generation.ImageCreationSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val PromptKey = "creation.prompt"
private const val SourceModeKey = "creation.sourceMode"
private const val SourceIdKey = "creation.sourceId"

class CreationLibraryViewModel(
    models: ModelRepository,
    profiles: AdvancedImageProfileRepository,
    private val simple: SimpleImageGenerationService,
    private val advanced: AdvancedImageGenerationService,
    private val media: MediaRepository,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val current = MutableStateFlow(CreationLibraryUiState(
        prompt = saved[PromptKey] ?: "",
        selection = saved.get<String>(SourceModeKey)?.let {
            CreationSourceRef(ImageCreationMode.valueOf(it), checkNotNull(saved[SourceIdKey]))
        },
    ))
    val state = current.asStateFlow()

    init {
        viewModelScope.launch {
            models.models.collect { rows ->
                val options = rows.filter { it.type == ModelType.IMAGE }.associate { it.id to it.displayName }
                current.update { it.copy(models = options) }
            }
        }
        viewModelScope.launch {
            profiles.profiles.collect { rows ->
                val options = rows.associate { it.id to it.name }
                current.update { it.copy(profiles = options) }
            }
        }
        viewModelScope.launch {
            media.images().collect { entries ->
                val works = entries.filter { it.creation != null }
                current.update { it.copy(works = works, worksLoaded = true) }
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
        current.update { it.copy(selection = source) }
    }

    fun generate() {
        val draft = current.value
        if (!draft.canGenerate || !current.compareAndSet(draft, draft.copy(busy = true, feedback = null))) return
        val source = requireNotNull(draft.selection)
        val work = ImageCreationSource(source.mode, source.id, ImageCreationOrigin.LIBRARY, draft.prompt.trim())
        viewModelScope.launch {
            val feedback = try {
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
            } catch (_: Exception) {
                CreationFeedback.Failure()
            }
            current.update { it.copy(busy = false, feedback = feedback) }
        }
    }
}

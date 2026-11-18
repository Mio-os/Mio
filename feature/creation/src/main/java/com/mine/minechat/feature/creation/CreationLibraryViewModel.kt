package com.mine.minechat.feature.creation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.generation.AdvancedImageGenerationService
import com.mine.minechat.core.domain.generation.ImageConfigurationError
import com.mine.minechat.core.domain.generation.SimpleImageGenerationService
import com.mine.minechat.core.domain.repository.*
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.generation.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class CreationLibraryState(val simple: List<Pair<String, String>> = emptyList(),
    val advanced: List<Pair<String, String>> = emptyList(), val works: List<MediaImageEntry> = emptyList(),
    val busy: Boolean = false, val status: String = "")

class CreationLibraryViewModel(models: ModelRepository, profiles: AdvancedImageProfileRepository,
    private val simple: SimpleImageGenerationService, private val advanced: AdvancedImageGenerationService,
    private val media: MediaRepository) : ViewModel() {
    private val busy = MutableStateFlow(false)
    private val status = MutableStateFlow("")
    val state = combine(models.models, profiles.profiles, media.images(), busy, status) { models, profiles, images, running, message ->
        CreationLibraryState(models.filter { it.type == ModelType.IMAGE }.map { it.id to it.displayName },
            profiles.map { it.id to it.name }, images.filter { it.creation != null }, running, message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CreationLibraryState())

    fun generate(mode: ImageCreationMode, id: String, prompt: String) {
        if (!busy.compareAndSet(false, true)) return
        status.value = ""
        val source = ImageCreationSource(mode, id, ImageCreationOrigin.LIBRARY, prompt.trim())
        viewModelScope.launch {
            try {
                when (mode) {
                    ImageCreationMode.SIMPLE -> simple.generate(id, prompt) { media.publishCreation(it, source) }
                    ImageCreationMode.ADVANCED -> advanced.generate(id, prompt, null) { media.publishCreation(it, source) }
                }
                status.value = "作品已保存"
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: ImageConfigurationError) { status.value = failure.message.orEmpty() }
            catch (failure: Exception) { status.value = "生成或交付失败，请检查连接与媒体存储；不会自动重试" }
            finally { busy.value = false }
        }
    }
}

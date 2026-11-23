package com.mine.mio.feature.creation

import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.core.model.generation.ImageCreationSource

data class CreationSourceRef(val mode: ImageCreationMode, val id: String)

sealed interface CreationFeedback {
    data class Progress(val label: String) : CreationFeedback
    data object Saved : CreationFeedback
    data class Failure(val reason: String? = null) : CreationFeedback
}

data class CreationLibraryUiState(
    val prompt: String = "",
    val selection: CreationSourceRef? = null,
    val models: Map<String, String>? = null,
    val profiles: Map<String, String>? = null,
    val works: List<MediaImageEntry> = emptyList(),
    val worksLoaded: Boolean = false,
    val busy: Boolean = false,
    val workflows: Map<String,com.mine.mio.core.comfy.ComfyWorkflow> = emptyMap(),
    val fields: Map<String,String> = emptyMap(),
    val feedback: CreationFeedback? = null,
) {
    fun options(mode: ImageCreationMode) = when (mode) {
        ImageCreationMode.SIMPLE -> models
        ImageCreationMode.ADVANCED -> profiles
    }

    fun sourceNameFor(creation: ImageCreationSource): String? =
        options(creation.mode)?.get(creation.bindingId)

    val sourceName: String? get() = selection?.let { options(it.mode)?.get(it.id) }
    val sourceMissing: Boolean get() = selection?.let { options(it.mode)?.containsKey(it.id) == false } == true
    val workflow get() = selection?.takeIf { it.mode == ImageCreationMode.ADVANCED }?.let { workflows[it.id] }
    val canGenerate: Boolean get() = !busy && (workflow != null || prompt.isNotBlank()) && sourceName != null
}

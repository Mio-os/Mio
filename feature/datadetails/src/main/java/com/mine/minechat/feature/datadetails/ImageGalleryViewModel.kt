package com.mine.minechat.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class ImageGalleryUiState(val entries: List<MediaImageEntry>? = null, val failed: Boolean = false)

@OptIn(ExperimentalCoroutinesApi::class)
class ImageGalleryViewModel(val repository: MediaRepository) : ViewModel() {
    private val revision = MutableStateFlow(0)
    val state = revision.flatMapLatest {
        repository.images().map { entries -> ImageGalleryUiState(entries) }
            .catch { emit(ImageGalleryUiState(failed = true)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ImageGalleryUiState())

    fun retry() { revision.update { it + 1 } }
}

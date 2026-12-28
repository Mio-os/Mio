package com.mine.mio.feature.datadetails

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import com.mine.mio.core.domain.attachment.ImageBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.asStateFlow
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.model.copyStreamBounded
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.model.sanitizeSingleFileName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class ImageGalleryUiState(val entries: List<MediaImageEntry>? = null, val failed: Boolean = false)

data class ImageGalleryOperation(
    val busy: Boolean = false,
    val failedCount: Int = 0,
    val confirmation: GalleryDeleteConfirmation? = null,
)

data class GalleryDeleteConfirmation(val references: Set<String>, val sessions: Int)

@OptIn(ExperimentalCoroutinesApi::class)
class ImageGalleryViewModel(val repository: MediaRepository) : ViewModel() {
    private val revision = MutableStateFlow(0)
    val state = revision.flatMapLatest {
        repository.images().map { entries -> ImageGalleryUiState(entries) }
            .catch { emit(ImageGalleryUiState(failed = true)) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ImageGalleryUiState())

    private val operationState = MutableStateFlow(ImageGalleryOperation())
    val operation = operationState.asStateFlow()

    fun retry() { revision.update { it + 1 } }

    fun importImages(resolver: ContentResolver, uris: List<Uri>) {
        if (uris.isEmpty()) return
        runOperation {
            withContext(Dispatchers.IO) {
                uris.count { uri ->
                    try {
                        val rawName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { if (it.moveToFirst()) it.getString(0) else null }
                        val name = sanitizeSingleFileName(rawName, "图片")
                        repository.importImage(ImageBytes { output ->
                            val input = resolver.openInputStream(uri)
                                ?: throw IllegalArgumentException("无法读取所选图片")
                            input.use { copyStreamBounded(it, output, MAX_GALLERY_IMPORT_BYTES, "图片") }
                        }, name)
                        false
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (e: Exception) {
                        MineLog.w("ImageGalleryVM", "导入图片失败: $uri", e)
                        true
                    }
                }
            }.let { ImageGalleryOperation(failedCount = it) }
        }
    }

    suspend fun unreferenced(references: Set<String>): Set<String> =
        repository.unreferencedImages(references)

    fun requestDelete(references: Set<String>) {
        if (references.isEmpty()) return
        runOperation {
            ImageGalleryOperation(confirmation = GalleryDeleteConfirmation(
                references, repository.countReferencingSessions(references),
            ))
        }
    }

    fun cancelDelete() { operationState.value = ImageGalleryOperation() }

    fun reportOperationFailure() { operationState.value = ImageGalleryOperation(failedCount = 1) }

    fun deleteConfirmed() {
        val references = operationState.value.confirmation?.references ?: return
        runOperation {
            repository.deleteImages(references)
            ImageGalleryOperation()
        }
    }

    private fun runOperation(action: suspend () -> ImageGalleryOperation) {
        if (operationState.value.busy) return
        operationState.value = ImageGalleryOperation(busy = true)
        viewModelScope.launch {
            operationState.value = try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                MineLog.w("ImageGalleryVM", "图片库操作失败", e)
                ImageGalleryOperation(failedCount = 1)
            }
        }
    }

    private companion object {
        const val MAX_GALLERY_IMPORT_BYTES = 40L * 1024L * 1024L
    }
}

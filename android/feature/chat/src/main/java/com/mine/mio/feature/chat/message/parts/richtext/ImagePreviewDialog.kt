package com.mine.mio.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.mediaview.MediaImagePreviewDialog
import com.mine.mio.feature.chat.message.ReadingOnEntry
import org.koin.compose.koinInject

@Composable
internal fun ImagePreviewDialog(
    src: String,
    onDismiss: () -> Unit,
    showGalleryDownload: Boolean = true,
    repository: MediaRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().media.library,
    initialImageSize: MediaImageSize? = null,
) {
    ReadingOnEntry()
    MediaImagePreviewDialog(repository, src, onDismiss, showActions = showGalleryDownload,
        initialImageSize = initialImageSize)
}

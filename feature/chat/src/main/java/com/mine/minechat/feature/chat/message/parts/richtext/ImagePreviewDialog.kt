package com.mine.minechat.feature.chat.message.parts.richtext

import androidx.compose.runtime.Composable
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImagePreviewDialog
import com.mine.minechat.feature.chat.message.LocalListAnchor
import com.mine.minechat.feature.chat.message.rememberReadingToken
import org.koin.compose.koinInject

@Composable
internal fun ImagePreviewDialog(
    src: String,
    onDismiss: () -> Unit,
    showGalleryDownload: Boolean = true,
    repository: MediaRepository = koinInject(),
) {
    rememberReadingToken(active = true, listAnchor = LocalListAnchor.current)
    MediaImagePreviewDialog(repository, src, onDismiss, showActions = showGalleryDownload)
}

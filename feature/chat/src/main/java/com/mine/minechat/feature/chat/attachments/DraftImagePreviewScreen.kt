package com.mine.minechat.feature.chat.attachments

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.domain.attachment.AttachmentPaths
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.domain.repository.MediaImageSize
import com.mine.minechat.core.mediaview.MediaImagePreviewContent
import com.mine.minechat.feature.chat.navigation.DraftImagePreviewRoute
import java.io.File
import org.koin.compose.koinInject

data class DraftImagePreviewSnapshot(
    val route: DraftImagePreviewRoute,
    val size: MediaImageSize?,
    val thumbnail: Painter?,
)

val LocalOpenDraftImagePreview = staticCompositionLocalOf<((DraftImagePreviewSnapshot) -> Unit)?> { null }

internal fun DraftImagePreviewRoute.sharedImageKey(): String =
    "draft-image:$sessionId:$attachmentIndex:$reference"

@Composable
fun DraftImagePreviewScreen(
    route: DraftImagePreviewRoute,
    snapshot: DraftImagePreviewSnapshot?,
    onBack: () -> Unit,
    repository: MediaRepository = koinInject(),
) {
    val file = AttachmentPaths.localPathOf(route.reference)?.let(::File)
    MediaImagePreviewContent(
        repository = repository,
        reference = route.reference,
        onDismiss = onBack,
        modifier = Modifier.fillMaxSize(),
        localFile = file,
        initialImageSize = snapshot?.size,
        imagePlaceholder = snapshot?.thumbnail,
        imageModifier = Modifier.sharedElementTransition(route.sharedImageKey()),
        showActions = false,
    )
}

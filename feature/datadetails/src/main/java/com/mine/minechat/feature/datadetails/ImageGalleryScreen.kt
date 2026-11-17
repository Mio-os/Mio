package com.mine.minechat.feature.datadetails

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.SettingsPage
import com.mine.minechat.core.designsystem.component.sharedElementTransition
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.core.mediaview.MediaImagePreviewContent
import com.mine.minechat.core.mediaview.MediaImageState
import com.mine.minechat.feature.datadetails.component.ImageGalleryTile
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

data class GalleryImagePreviewSnapshot(
    val reference: String,
    val image: MediaImageState,
    val aspectRatio: Float?,
    val thumbnail: Painter?,
)

@Composable
fun ImageGalleryScreen(
    onBack: () -> Unit,
    onImageClick: (GalleryImagePreviewSnapshot) -> Unit,
    viewModel: ImageGalleryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ImageGalleryContent(state, onBack, viewModel::retry) { entry ->
        ImageGalleryTile(
            entry = entry,
            repository = viewModel.repository,
            imageModifier = Modifier.sharedElementTransition(galleryImageKey(entry.reference)),
            onOpen = onImageClick,
        )
    }
}

@Composable
fun GalleryImagePreviewScreen(
    reference: String,
    snapshot: GalleryImagePreviewSnapshot?,
    onBack: () -> Unit,
    repository: MediaRepository = koinInject(),
) {
    MediaImagePreviewContent(
        repository = repository,
        reference = reference,
        onDismiss = onBack,
        modifier = Modifier.fillMaxSize(),
        imageAspectRatio = snapshot?.aspectRatio,
        imagePlaceholder = snapshot?.thumbnail,
        imageModifier = Modifier.sharedElementTransition(galleryImageKey(reference)),
        initialImage = snapshot?.image,
    )
}

private fun galleryImageKey(reference: String) = "gallery-image:$reference"

@Composable
private fun ImageGalleryContent(
    state: ImageGalleryUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    tile: @Composable (MediaImageEntry) -> Unit,
) {
    SettingsPage(stringResource(R.string.datadetails_image), onBack, contentScrollable = false) {
        val entries = state.entries
        if (!entries.isNullOrEmpty()) {
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(2),
                modifier = Modifier.fillMaxSize(),
                verticalItemSpacing = Dimens.spacingM,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
            ) {
                items(entries, key = { it.reference }) { tile(it) }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    state.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.image_gallery_error))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.image_gallery_retry)) }
                    }
                    entries == null -> CircularProgressIndicator()
                    else -> Text(stringResource(R.string.image_gallery_empty))
                }
            }
        }
    }
}

@Preview
@Composable
private fun ImageGalleryPreview() {
    MineChatTheme { ImageGalleryContent(ImageGalleryUiState(emptyList()), {}, {}) {} }
}

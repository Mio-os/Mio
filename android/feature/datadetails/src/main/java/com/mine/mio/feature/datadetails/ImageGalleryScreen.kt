package com.mine.mio.feature.datadetails

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.mine.mio.feature.datadetails.component.GalleryActions
import com.mine.mio.feature.datadetails.component.GalleryDeleteDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import com.mine.mio.core.designsystem.component.CenteredScrollableBox
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.LocalSettingsTabsTopInset
import com.mine.mio.core.designsystem.component.MioCircularProgressIndicator
import com.mine.mio.core.designsystem.component.MioLinearProgressIndicator
import com.mine.mio.core.designsystem.component.MioTextButton
import com.mine.mio.core.designsystem.component.SettingsPage
import com.mine.mio.core.designsystem.component.rememberVibrator
import com.mine.mio.core.designsystem.component.sharedBoundsTransition
import com.mine.mio.core.designsystem.component.sharedElementTransition
import com.mine.mio.core.designsystem.component.sharedTransitionOverlayFade
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.domain.repository.MediaImageSize
import com.mine.mio.core.domain.repository.MediaRepository
import com.mine.mio.core.mediaview.MediaImagePreviewContent
import com.mine.mio.core.mediaview.MediaImageState
import com.mine.mio.feature.datadetails.component.ImageGalleryTile
import com.mine.mio.feature.datadetails.component.galleryImageTileShape
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioSpacing

private const val GalleryPanelOverlayZIndex = 1f
private const val GalleryTitleOverlayZIndex = 2f

data class GalleryImagePreviewSnapshot(
    val reference: String,
    val image: MediaImageState,
    val size: MediaImageSize?,
    val thumbnail: Painter?,
)

@Composable
fun ImageGalleryScreen(
    onBack: () -> Unit,
    onImageClick: (GalleryImagePreviewSnapshot) -> Unit,
    viewModel: ImageGalleryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val operation by viewModel.operation.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        viewModel.importImages(resolver, it)
    }
    val scope = rememberCoroutineScope()
    val vibrate = rememberVibrator()
    var selection by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    val toggleSelection = { selection = if (selection == null) arrayListOf() else null }
    BackHandler(enabled = selection != null && LocalNavForeground.current) { selection = null }
    ImageGalleryContent(state, onBack, viewModel::retry, operation, actions = {
        GalleryActions(
            selecting = selection != null,
            selectionCount = selection?.size ?: 0,
            hasImages = !state.entries.isNullOrEmpty(),
            busy = operation.busy,
            onAdd = { picker.launch(arrayOf("image/*")) },
            onToggleSelection = toggleSelection,
            onDelete = { viewModel.requestDelete(selection.orEmpty().toSet()) },
            onSelectUnused = {
                val before = selection
                scope.launch {
                    try {
                        val unused = viewModel.unreferenced(state.entries.orEmpty().map { it.reference }.toSet())
                        if (selection === before) selection = ArrayList(unused)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        viewModel.reportOperationFailure()
                    }
                }
            },
        )
    }) { entry ->
        val selected = selection?.contains(entry.reference)
        ImageGalleryTile(
            entry = entry,
            repository = viewModel.repository,
            imageModifier = Modifier.sharedElementTransition(
                key = galleryImageKey(entry.reference),
                restShape = galleryImageTileShape(),
            ),
            titleModifier = Modifier.galleryTitleTransition(entry.reference),
            selected = selected,
            onLongPress = {
                if (selection == null && !operation.busy) {
                    vibrate(25L)
                    selection = arrayListOf(entry.reference)
                }
            },
            onOpen = {
                val current = selection
                if (current == null) onImageClick(it)
                else if (!operation.busy) selection = ArrayList(
                    if (selected == true) current - entry.reference else current + entry.reference,
                )
            },
        )
    }
    operation.confirmation?.let {
        GalleryDeleteDialog(it, onDelete = { viewModel.deleteConfirmed(); selection = null },
            onCancel = viewModel::cancelDelete)
    }
}

@Composable
fun GalleryImagePreviewScreen(
    reference: String,
    snapshot: GalleryImagePreviewSnapshot?,
    onBack: () -> Unit,
    repository: MediaRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().media.library,
) {
    MediaImagePreviewContent(
        repository = repository,
        reference = reference,
        onDismiss = onBack,
        modifier = Modifier.fillMaxSize(),
        initialImageSize = snapshot?.size,
        imagePlaceholder = snapshot?.thumbnail,
        imageModifier = Modifier.sharedElementTransition(
            key = galleryImageKey(reference),
            otherShape = galleryImageTileShape(),
        ),
        initialImage = snapshot?.image,
        titleModifier = Modifier.galleryTitleTransition(reference),
        panelModifier = Modifier.sharedTransitionOverlayFade(GalleryPanelOverlayZIndex),
    )
}

private fun galleryImageKey(reference: String) = "gallery-image:$reference"

@Composable
private fun Modifier.galleryTitleTransition(reference: String): Modifier =
    sharedBoundsTransition("gallery-title:$reference", zIndexInOverlay = GalleryTitleOverlayZIndex)

@Composable
private fun ImageGalleryContent(
    state: ImageGalleryUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    operation: ImageGalleryOperation = ImageGalleryOperation(),
    actions: @Composable RowScope.() -> Unit = {},
    tile: @Composable (MediaImageEntry) -> Unit,
) {
    SettingsPage(stringResource(R.string.datadetails_image), onBack, topBarActions = actions, contentScrollable = false) {
        val topInset = LocalSettingsTabsTopInset.current
        if (operation.failedCount > 0) {
            Text(stringResource(R.string.image_gallery_action_failed, operation.failedCount), Modifier.padding(top = topInset))
        }
        val contentTop = if (operation.failedCount > 0) 0.dp else topInset
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val entries = state.entries
            when {
                !entries.isNullOrEmpty() -> LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(2),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = contentTop),
                    verticalItemSpacing = MaterialTheme.mioSpacing.m,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
                ) { items(entries, key = { it.reference }) { tile(it) } }
                state.failed -> CenteredScrollableBox(Modifier.fillMaxSize()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.image_gallery_error))
                        MioTextButton(onClick = onRetry) { Text(stringResource(R.string.image_gallery_retry)) }
                    }
                }
                entries == null -> com.mine.mio.core.designsystem.component.LoadableContent(
                    loaded = false,
                    modifier = Modifier.fillMaxSize(),
                    placeholder = { CenteredScrollableBox(Modifier.fillMaxSize()) { MioCircularProgressIndicator() } },
                ) {}
                else -> EmptyStateHint(stringResource(R.string.image_gallery_empty), Modifier.fillMaxSize())
            }
            if (operation.busy) {
                MioLinearProgressIndicator(
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = contentTop).fillMaxWidth(),
                )
            }
        }
    }
}

@Preview
@Composable
private fun ImageGalleryPreview() {
    MioTheme { ImageGalleryContent(ImageGalleryUiState(emptyList()), {}, {}) {} }
}

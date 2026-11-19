package com.mine.minechat.feature.creation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.minechat.core.domain.generation.VideoPhase
import com.mine.minechat.core.domain.generation.VideoTask
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.creation.component.ImageSourceSheet
import com.mine.minechat.feature.creation.component.RecentCreationItem
import com.mine.minechat.feature.creation.component.SketchComposer
import com.mine.minechat.feature.creation.component.groupLabel
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private val emptyCardCorner = 18.dp
private val emptyCardPaddingV = 24.dp
private val gridSidePadding = Dimens.pageSideInset

@Composable
fun CreationLibraryScreen(inset: Dp, open: (String) -> Unit, vm: CreationLibraryViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val media = koinInject<MediaRepository>()
    val videos = koinViewModel<VideoCreationModel>()
    val tasks by videos.service.tasks.collectAsStateWithLifecycle(emptyList())
    CreationLibraryContent(state, inset, vm::editPrompt, vm::selectSource, vm::generate, tasks,
        editField = vm::editField, imageTasks = { ComfyImageTaskList() }, videoEditor = { VideoComposer(videos) }, videoItem = { VideoCreationItem(it, videos.service) }) { entry ->
        val creation = requireNotNull(entry.creation)
        val badge = state.sourceNameFor(creation) ?: stringResource(creation.mode.groupLabel)
        RecentCreationItem(entry, media, sourceBadge = badge, onOpen = { open(entry.reference) })
    }
}

@Composable
private fun CreationLibraryContent(
    state: CreationLibraryUiState,
    inset: Dp,
    editPrompt: (String) -> Unit,
    selectSource: (CreationSourceRef) -> Unit,
    generate: () -> Unit,
    videos: List<VideoTask> = emptyList(),
    editField: (String,String)->Unit = { _,_ -> },
    imageTasks: @Composable () -> Unit = {},
    videoEditor: @Composable () -> Unit = {},
    videoItem: @Composable (VideoTask) -> Unit = {},
    work: @Composable (MediaImageEntry) -> Unit,
) {
    var video by rememberSaveable { mutableStateOf(false) }
    val recent = remember(state.works, videos, video) {
        (if (video) videos.filter { it.phase == VideoPhase.DONE }.map { RecentWork(it.updated, it.id, video = it) }
         else state.works.map { RecentWork(it.time ?: 0L, it.reference, image = it) })
            .sortedByDescending { it.time }
    }
    var showSources by remember { mutableStateOf(false) }
    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(
            start = gridSidePadding,
            end = gridSidePadding,
            top = Dimens.spacingL,
            bottom = inset + Dimens.spacingL,
        ),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalItemSpacing = Dimens.spacingM,
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            Text(
                text = stringResource(R.string.creation_question),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                FilterChip(selected = !video, onClick = { video = false }, label = { Text("图片") })
                FilterChip(selected = video, onClick = { video = true }, label = { Text("视频") })
            }
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            if (video) videoEditor() else Column {
                SketchComposer(state, editPrompt, openSources = { showSources = true }, generate = generate)
                state.workflow?.let { com.mine.minechat.core.comfyeditor.ComfyArguments(it,state.fields,editField) }
                imageTasks()
            }
        }
        if (video) items(videos.filter { it.phase != VideoPhase.DONE && it.phase != VideoPhase.DELETING }, key = { it.id },
            span = { StaggeredGridItemSpan.FullLine }) { videoItem(it) }
        item(span = StaggeredGridItemSpan.FullLine) {
            RecentWorksHeader(count = recent.size)
        }
        if (state.worksLoaded && recent.isEmpty()) item(span = StaggeredGridItemSpan.FullLine) {
            EmptyWorksCard()
        }
        items(recent, key = { it.key }, contentType = { if (it.video == null) "image" else "video" }) {
            it.image?.let { image -> work(image) }
            it.video?.let { video -> videoItem(video) }
        }
    }
    if (showSources) {
        ImageSourceSheet(state, select = { selectSource(it); showSources = false }, dismiss = { showSources = false })
    }
}

@Composable
private fun RecentWorksHeader(count: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = Dimens.spacingS),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.creation_recent),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        if (count > 0) {
            Text(
                text = stringResource(R.string.creation_count, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EmptyWorksCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(emptyCardCorner),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        EmptyStateHint(
            text = stringResource(R.string.creation_empty_works),
            modifier = Modifier.padding(vertical = emptyCardPaddingV, horizontal = Dimens.spacingL),
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun CreationPreview() = MineChatTheme {
    CreationLibraryContent(CreationLibraryUiState(worksLoaded = true), Dimens.spacingL, {}, {}, {}) {}
}

private data class RecentWork(val time: Long, val key: String, val image: MediaImageEntry? = null, val video: VideoTask? = null)

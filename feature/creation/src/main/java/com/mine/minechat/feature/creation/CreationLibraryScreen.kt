package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.saveable.rememberSaveable
import com.mine.minechat.core.domain.generation.VideoPhase
import com.mine.minechat.core.domain.generation.VideoTask
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.creation.component.ImageSourceSheet
import com.mine.minechat.feature.creation.component.RecentCreationItem
import com.mine.minechat.feature.creation.component.SketchComposer
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun CreationLibraryScreen(inset: Dp, open: (String) -> Unit, vm: CreationLibraryViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val media = koinInject<MediaRepository>()
    val videos = koinViewModel<VideoCreationModel>()
    val tasks by videos.service.tasks.collectAsStateWithLifecycle(emptyList())
    CreationLibraryContent(state, inset, vm::editPrompt, vm::selectSource, vm::generate, tasks,
        editField = vm::editField, imageTasks = { ComfyImageTaskList() }, videoEditor = { VideoComposer(videos) }, videoItem = { VideoCreationItem(it, videos.service) }) { entry ->
        RecentCreationItem(entry, media, onOpen = { open(entry.reference) })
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
    LazyVerticalGrid(
        columns = GridCells.Fixed(2), modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(start = Dimens.pageSideInset, end = Dimens.pageSideInset,
            top = Dimens.spacingL, bottom = inset + Dimens.spacingL),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalArrangement = Arrangement.spacedBy(Dimens.spacingM),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.spacingXs)) {
                Text(stringResource(R.string.creation_library), style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.creation_question), style = MaterialTheme.typography.headlineMedium)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spacingS)) {
                FilterChip(selected = !video, onClick = { video = false }, label = { Text("图片") })
                FilterChip(selected = video, onClick = { video = true }, label = { Text("视频") })
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            if (video) videoEditor() else Column {
                SketchComposer(state, editPrompt, openSources = { showSources = true }, generate = generate)
                state.workflow?.let { com.mine.minechat.core.comfyeditor.ComfyArguments(it,state.fields,editField) }
                imageTasks()
            }
        }
        if (video) items(videos.filter { it.phase != VideoPhase.DONE && it.phase != VideoPhase.DELETING }, key = { it.id },
            span = { GridItemSpan(maxLineSpan) }) { videoItem(it) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.creation_recent), Modifier.padding(top = Dimens.spacingS),
                style = MaterialTheme.typography.titleMedium)
        }
        if (state.worksLoaded && recent.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyStateHint(stringResource(R.string.creation_empty_works))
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

@Preview(showBackground = true)
@Composable
private fun CreationPreview() = MineChatTheme {
    CreationLibraryContent(CreationLibraryUiState(worksLoaded = true), Dimens.spacingL, {}, {}, {}) {}
}

private data class RecentWork(val time: Long, val key: String, val image: MediaImageEntry? = null, val video: VideoTask? = null)

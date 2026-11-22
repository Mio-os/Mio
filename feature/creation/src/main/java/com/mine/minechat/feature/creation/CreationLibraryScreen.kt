package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.comfyeditor.ComfyArguments
import com.mine.minechat.core.designsystem.component.EmptyStateHint
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.designsystem.theme.MineChatTheme
import com.mine.minechat.core.domain.generation.ComfyImageJobs
import com.mine.minechat.core.domain.generation.ImageJob
import com.mine.minechat.core.domain.generation.VideoPhase
import com.mine.minechat.core.domain.generation.VideoTask
import com.mine.minechat.core.domain.repository.MediaImageEntry
import com.mine.minechat.core.domain.repository.MediaRepository
import com.mine.minechat.feature.creation.component.CreationHeaderRow
import com.mine.minechat.feature.creation.component.ImageSourceSheet
import com.mine.minechat.feature.creation.component.RecentCreationItem
import com.mine.minechat.feature.creation.component.RecentWorksHeader
import com.mine.minechat.feature.creation.component.SketchComposer
import com.mine.minechat.feature.creation.component.VideoWorkCard
import com.mine.minechat.feature.creation.component.groupLabel
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

private val emptyWorksPaddingV = 36.dp

@Composable
fun CreationLibraryScreen(inset: Dp, open: (String) -> Unit, vm: CreationLibraryViewModel = koinViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val media = koinInject<MediaRepository>()
    val imageJobs = koinInject<ComfyImageJobs>()
    val rawImageJobs by imageJobs.jobs.collectAsStateWithLifecycle(emptyList())
    val videos = koinViewModel<VideoCreationModel>()
    val tasks by videos.service.tasks.collectAsStateWithLifecycle(emptyList())
    CreationLibraryContent(
        state = state,
        inset = inset,
        editPrompt = vm::editPrompt,
        selectSource = vm::selectSource,
        generate = vm::generate,
        imageJobs = rawImageJobs,
        videos = tasks,
        editField = vm::editField,
        imageTaskItem = { ComfyImageTaskCard(it, imageJobs) },
        videoEditor = { video, onVideoChange -> VideoComposer(videos, video, onVideoChange) },
        videoTaskItem = { VideoTaskCard(it, videos.service) },
        videoWorkItem = { VideoWorkCard(it, videos.service) },
    ) { entry ->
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
    imageJobs: List<ImageJob> = emptyList(),
    videos: List<VideoTask> = emptyList(),
    editField: (String, String) -> Unit = { _, _ -> },
    imageTaskItem: @Composable (ImageJob) -> Unit = {},
    videoEditor: @Composable (Boolean, (Boolean) -> Unit) -> Unit = { _, _ -> },
    videoTaskItem: @Composable (VideoTask) -> Unit = {},
    videoWorkItem: @Composable (VideoTask) -> Unit = {},
    work: @Composable (MediaImageEntry) -> Unit,
) {
    var video by rememberSaveable { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    val activeImages = remember(imageJobs) {
        imageJobs.filter { it.owner == "library" && it.state != "已保存" }
    }
    val activeVideos = remember(videos) {
        videos.filter { it.phase != VideoPhase.DONE && it.phase != VideoPhase.DELETING && it.phase != VideoPhase.DELETED }
    }
    val recent = remember(state.works, videos, video) {
        (if (video) videos.filter { it.phase == VideoPhase.DONE }.map { RecentWork(it.updated, it.id, video = it) }
        else state.works.map { RecentWork(it.time ?: 0L, it.reference, image = it) })
            .sortedByDescending { it.time }
    }

    LazyVerticalStaggeredGrid(
        columns = StaggeredGridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(
            start = Dimens.pageSideInset,
            end = Dimens.pageSideInset,
            top = Dimens.spacingL,
            bottom = inset + Dimens.spacingL,
        ),
        horizontalArrangement = Arrangement.spacedBy(Dimens.spacingM),
        verticalItemSpacing = Dimens.spacingM,
    ) {
        item(span = StaggeredGridItemSpan.FullLine) {
            CreationHeaderRow()
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            if (video) {
                videoEditor(video) { video = it }
            } else {
                SketchComposer(
                    state = state,
                    video = video,
                    onVideoChange = { video = it },
                    editPrompt = editPrompt,
                    openSources = { showSources = true },
                    generate = generate,
                    extraFields = state.workflow?.let { graph -> { ComfyArguments(graph, state.fields, editField) } },
                )
            }
        }
        if (!video) {
            items(activeImages, key = { "imgTask:${it.id}" }, span = { StaggeredGridItemSpan.FullLine }) {
                imageTaskItem(it)
            }
        } else {
            items(activeVideos, key = { "task:${it.id}" }, span = { StaggeredGridItemSpan.FullLine }) {
                videoTaskItem(it)
            }
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            RecentWorksHeader(count = recent.size)
        }
        if ((video || state.worksLoaded) && recent.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) {
                EmptyStateHint(
                    text = stringResource(if (video) R.string.creation_empty_video_works else R.string.creation_empty_works),
                    modifier = Modifier.padding(vertical = emptyWorksPaddingV),
                )
            }
        }
        items(recent, key = { it.key }, contentType = { if (it.video == null) "image" else "video" }) { item ->
            item.image?.let { work(it) }
            item.video?.let { videoWorkItem(it) }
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

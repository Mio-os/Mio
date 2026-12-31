package com.mine.mio.feature.creation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import com.mine.mio.core.comfyeditor.ComfyArguments
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.TopLevelPage
import com.mine.mio.core.designsystem.theme.MioTheme
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.generation.VideoPhase
import com.mine.mio.core.domain.generation.VideoTask
import com.mine.mio.core.domain.repository.MediaImageEntry
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.feature.creation.component.ImageSourceSheet
import com.mine.mio.feature.creation.component.RecentCreationItem
import com.mine.mio.feature.creation.component.RecentWorksHeader
import com.mine.mio.feature.creation.component.SketchComposer
import com.mine.mio.feature.creation.component.VideoWorkCard
import com.mine.mio.feature.creation.component.groupLabel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import androidx.compose.material3.MaterialTheme
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

private const val TAG = "CreationLibraryScreen"
private val emptyWorksPaddingV = 36.dp

internal fun safeVideoTasksFlow(raw: Flow<List<VideoTask>>): Flow<List<VideoTask>> =
    raw.catch { e ->
        MineLog.w(TAG, "收集视频任务列表失败", e)
        emit(emptyList())
    }

@Composable
fun CreationLibraryScreen(
    inset: Dp,
    open: (String) -> Unit,
    vm: CreationLibraryViewModel? = null,
) {
    val selection = remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<com.mine.mio.core.domain.ChatSelection>() }
    val activeNodeId = selection?.activeNodeId?.collectAsStateWithLifecycle()?.value.orEmpty()
    val resolvedVm = vm ?: koinViewModel(key = "creation:$activeNodeId")
    val state by resolvedVm.state.collectAsStateWithLifecycle()
    val media = koinInject<MioApi>().media.library
    val videos = koinViewModel<VideoCreationModel>(key = "creation-video:$activeNodeId")
    val safeTasks = remember(videos.service) { safeVideoTasksFlow(videos.service.tasks) }
    val tasks by safeTasks.collectAsStateWithLifecycle(emptyList())
    CreationLibraryContent(
        state = state,
        inset = inset,
        editPrompt = resolvedVm::editPrompt,
        selectSource = resolvedVm::selectSource,
        generate = resolvedVm::generate,
        videos = tasks,
        editField = resolvedVm::editField,
        videoEditor = { video, onVideoChange -> VideoComposer(videos, video, onVideoChange) },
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
    videos: List<VideoTask> = emptyList(),
    editField: (String, String) -> Unit = { _, _ -> },
    videoEditor: @Composable (Boolean, (Boolean) -> Unit) -> Unit = { _, _ -> },
    videoWorkItem: @Composable (VideoTask) -> Unit = {},
    work: @Composable (MediaImageEntry) -> Unit,
) {
    var video by rememberSaveable { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    val recent = remember(state.works, videos, video) {
        (if (video) videos.filter { it.phase == VideoPhase.DONE }.map { RecentWork(it.updated, it.id, video = it) }
        else state.works.map { RecentWork(it.time ?: 0L, it.reference, image = it) })
            .sortedByDescending { it.time }
    }

    TopLevelPage(
        title = stringResource(R.string.creation_library),
        bottomOverlayInset = inset,
        contentScrollable = false,
        applyHorizontalPadding = false,
    ) { topInset, bottomInset ->
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = MaterialTheme.mioBaselines.pageSideInset,
                end = MaterialTheme.mioBaselines.pageSideInset,
                top = topInset,
                bottom = bottomInset,
            ),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.mioSpacing.m),
            verticalItemSpacing = MaterialTheme.mioSpacing.m,
        ) {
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
    }
    if (showSources) {
        ImageSourceSheet(state, select = { selectSource(it); showSources = false }, dismiss = { showSources = false })
    }
}

@Preview(showBackground = true)
@Composable
private fun CreationPreview() = MioTheme {
    CreationLibraryContent(CreationLibraryUiState(worksLoaded = true), MaterialTheme.mioSpacing.l, {}, {}, {}) {}
}

private data class RecentWork(val time: Long, val key: String, val image: MediaImageEntry? = null, val video: VideoTask? = null)

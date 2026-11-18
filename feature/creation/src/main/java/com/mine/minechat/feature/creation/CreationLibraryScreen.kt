package com.mine.minechat.feature.creation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material3.MaterialTheme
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
    CreationLibraryContent(state, inset, vm::editPrompt, vm::selectSource, vm::generate) { entry ->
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
    work: @Composable (MediaImageEntry) -> Unit,
) {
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
            SketchComposer(state, editPrompt, openSources = { showSources = true }, generate = generate)
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(stringResource(R.string.creation_recent), Modifier.padding(top = Dimens.spacingS),
                style = MaterialTheme.typography.titleMedium)
        }
        if (state.worksLoaded && state.works.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyStateHint(stringResource(R.string.creation_empty_works))
        }
        items(state.works, key = { it.reference }, contentType = { "image" }) { work(it) }
    }
    if (showSources) {
        ImageSourceSheet(state, select = { selectSource(it); showSources = false }, dismiss = { showSources = false })
    }
}

@Preview(showBackground = true)
@Composable
private fun CreationPreview() = MineChatTheme {
    CreationLibraryContent(CreationLibraryUiState(worksLoaded = true), Dimens.spacingL, {}, {}, {}, {})
}

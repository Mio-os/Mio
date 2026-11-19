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
    CreationLibraryContent(state, inset, vm::editPrompt, vm::selectSource, vm::generate) { entry ->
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
    work: @Composable (MediaImageEntry) -> Unit,
) {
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
            SketchComposer(state, editPrompt, openSources = { showSources = true }, generate = generate)
        }
        item(span = StaggeredGridItemSpan.FullLine) {
            RecentWorksHeader(count = state.works.size)
        }
        if (state.worksLoaded && state.works.isEmpty()) {
            item(span = StaggeredGridItemSpan.FullLine) { EmptyWorksCard() }
        }
        items(state.works, key = { it.reference }, contentType = { "image" }) { work(it) }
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
    CreationLibraryContent(CreationLibraryUiState(worksLoaded = true), Dimens.spacingL, {}, {}, {}, {})
}

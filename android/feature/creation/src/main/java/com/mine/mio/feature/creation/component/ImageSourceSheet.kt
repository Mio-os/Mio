package com.mine.mio.feature.creation.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.mio.core.designsystem.component.EmptyStateHint
import com.mine.mio.core.designsystem.component.EntityOptionRow
import com.mine.mio.core.designsystem.component.providerBrandIconSpec
import com.mine.mio.core.designsystem.theme.styleColors
import com.mine.mio.core.model.generation.ImageCreationMode
import com.mine.mio.feature.creation.CreationLibraryUiState
import com.mine.mio.feature.creation.CreationSourceRef
import com.mine.mio.feature.creation.R
import com.mine.mio.core.designsystem.component.MioModalBottomSheet
import com.mine.mio.core.designsystem.theme.mioBaselines
import com.mine.mio.core.designsystem.theme.mioSpacing

internal val ImageCreationMode.groupLabel: Int get() = when (this) {
    ImageCreationMode.SIMPLE -> R.string.creation_source_models
    ImageCreationMode.ADVANCED -> R.string.creation_source_profiles
}

@Composable
internal fun ImageSourceSheet(state: CreationLibraryUiState, select: (CreationSourceRef) -> Unit, dismiss: () -> Unit) {
    val models = remember(state.models) { state.models?.toList() }
    val profiles = remember(state.profiles) { state.profiles?.toList() }
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    MioModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        LazyColumn(contentPadding = PaddingValues(start = MaterialTheme.mioBaselines.pageSideInset, end = MaterialTheme.mioBaselines.pageSideInset, top = MaterialTheme.mioSpacing.s, bottom = MaterialTheme.mioSpacing.xxl)) {
            item(key = "title", contentType = "title") { Text(stringResource(R.string.creation_select_source), style = MaterialTheme.typography.titleMedium) }
            ImageCreationMode.entries.forEach { mode ->
                val options = if (mode == ImageCreationMode.SIMPLE) models else profiles
                item(key = "header:${mode.name}", contentType = "header") {
                    Text(stringResource(mode.groupLabel), Modifier.padding(top = MaterialTheme.mioSpacing.l, bottom = MaterialTheme.mioSpacing.xs),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.styleColors.colorScheme.primary)
                }
                if (options.isNullOrEmpty()) item(key = "empty:${mode.name}", contentType = "empty") {
                    com.mine.mio.core.designsystem.component.LoadableListContent(
                        loaded = options != null,
                        isEmpty = true,
                        emptyText = stringResource(R.string.creation_empty_source),
                        skeleton = { EmptyStateHint(stringResource(R.string.creation_loading_source)) },
                        emptyContent = { EmptyStateHint(stringResource(R.string.creation_empty_source)) },
                    ) {}
                } else items(options, key = { (id, _) -> "${mode.name}:$id" }, contentType = { "option" }) { (id, name) ->
                    val source = CreationSourceRef(mode, id)
                    EntityOptionRow(
                        name = name,
                        icon = providerBrandIconSpec(name),
                        selected = state.selection == source,
                        onClick = { select(source) },
                    )
                }
            }
        }
    }
}

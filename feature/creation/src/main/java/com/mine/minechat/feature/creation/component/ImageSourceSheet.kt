package com.mine.minechat.feature.creation.component

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.mine.minechat.core.designsystem.component.EntityOptionRow
import com.mine.minechat.core.designsystem.theme.Dimens
import com.mine.minechat.core.model.generation.ImageCreationMode
import com.mine.minechat.feature.creation.CreationLibraryUiState
import com.mine.minechat.feature.creation.CreationSourceRef
import com.mine.minechat.feature.creation.R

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
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState) {
        LazyColumn(contentPadding = PaddingValues(horizontal = Dimens.pageSideInset, vertical = Dimens.spacingS)) {
            item { Text(stringResource(R.string.creation_select_source), style = MaterialTheme.typography.titleLarge) }
            ImageCreationMode.entries.forEach { mode ->
                val simple = mode == ImageCreationMode.SIMPLE
                val options = if (simple) models else profiles
                item {
                    Text(stringResource(mode.groupLabel), Modifier.padding(top = Dimens.spacingL, bottom = Dimens.spacingXs),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                if (options.isNullOrEmpty()) item {
                    val message = when {
                        options == null -> R.string.creation_loading_source
                        simple -> R.string.creation_empty_models
                        else -> R.string.creation_empty_profiles
                    }
                    Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
                } else items(options, key = { (id, _) -> "${mode.name}:$id" }) { (id, name) ->
                    val source = CreationSourceRef(mode, id)
                    EntityOptionRow(name = name, selected = state.selection == source, onClick = { select(source) })
                }
            }
        }
    }
}

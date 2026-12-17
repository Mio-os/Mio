package com.mine.mio.feature.preset

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.LocalNavForeground
import com.mine.mio.core.designsystem.component.rememberAppSnackbarState
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.feature.preset.component.PresetDetailContent
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel

@Composable
fun PresetDetailScreen(
    presetId: String,
    fallback: TavernPreset? = null,
    viewModel: PresetDetailViewModel = koinViewModel(),
    onBack: () -> Unit = {},
    onEntryClick: (PresetEntry) -> Unit = {},
) {
    remember(viewModel, fallback) { fallback?.let(viewModel::seed); true }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarState = rememberAppSnackbarState()
    val scope = rememberCoroutineScope()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(presetId) { viewModel.load(presetId) }
    LaunchedEffect(viewModel) { viewModel.events.collect { snackbarState.show(it) } }

    val saveAndBack: () -> Unit = {
        scope.launch {
            if (viewModel.saveIfDirty()) {
                onBack()
            }
        }
    }
    BackHandler(enabled = LocalNavForeground.current) { saveAndBack() }

    PresetDetailContent(
        uiState = uiState,
        selectedTab = selectedTab,
        onTabSelect = { selectedTab = it },
        onBack = saveAndBack,
        onDiscard = onBack,
        onNameChange = viewModel::onNameChange,
        onSquashChange = viewModel::onSquashChange,
        onEntryClick = { entryIndex ->
            scope.launch {
                if (viewModel.saveIfDirty()) {
                    viewModel.entryOf(entryIndex)?.let(onEntryClick)
                }
            }
        },
        onCreateEntry = viewModel::onCreateEntry,
        onToggleEntry = viewModel::onToggleEntry,
        onMountEntry = viewModel::onMountEntry,
        onUnmountEntry = viewModel::onUnmountEntry,
        onDeleteEntry = viewModel::onDeleteEntry,
        onMoveEntry = viewModel::onMoveEntry,
    )
}

package com.mine.mio.feature.pets.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.mine.mio.feature.pets.pack.PetPackStore
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Serializable
data object PetModelsDestination : NavKey

@Composable
fun PetModelsRoute(onBack: () -> Unit) {
    val viewModel = koinViewModel<PetModelsViewModel>()
    val store = koinInject<PetPackStore>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::import)
    }
    PetModelsScreen(
        state = state,
        onBack = onBack,
        onImport = { picker.launch(PetZipTypes) },
        onUse = viewModel::use,
        onDelete = viewModel::delete,
        onLoadPack = { path -> store.load(path, PetActionsSheetPreviewPx) },
    )
}

private val PetZipTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

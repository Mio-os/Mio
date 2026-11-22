package com.mine.minechat.feature.pets.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel

@Serializable
data object PetModelsDestination : NavKey

@Composable
fun PetModelsRoute(onBack: () -> Unit) {
    val viewModel = koinViewModel<PetModelsViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::import)
    }
    PetModelsScreen(state, onBack, { picker.launch(PetZipTypes) }, viewModel::use, viewModel::delete)
}

private val PetZipTypes = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")

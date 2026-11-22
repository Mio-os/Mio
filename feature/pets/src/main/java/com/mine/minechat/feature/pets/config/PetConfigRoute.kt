package com.mine.minechat.feature.pets.config

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun PetConfigRoute(onBack: () -> Unit) {
    val viewModel = koinViewModel<PetConfigViewModel>()
    val state by viewModel.state.collectAsStateWithLifecycle()
    PetConfigScreen(state, onBack, viewModel::bind, viewModel::resolution, viewModel::bindTts, viewModel::autoSpeak)
}

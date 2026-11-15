package com.mine.minechat.feature.settings

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class KnowledgeMemoryViewModel(initialTab: Int, private val savedState: SavedStateHandle) : ViewModel() {
    private val selected = savedState.getStateFlow("selectedTab", initialTab)
    val uiState = selected.map(::KnowledgeMemoryUiState)
        .stateIn(viewModelScope, SharingStarted.Eagerly, KnowledgeMemoryUiState(selected.value))

    fun selectTab(tab: Int) {
        require(tab in 0..1)
        savedState["selectedTab"] = tab
    }
}

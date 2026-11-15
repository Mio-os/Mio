package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.model.WebSearchSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WebSearchListViewModel(private val repository: WebSearchSettingsRepository) : ViewModel() {
    val state: StateFlow<WebSearchSettings?> = repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun onSetEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setEnabled(enabled) }
    }

    fun onSetServiceEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch { repository.setServiceEnabled(id, enabled) }
    }
}

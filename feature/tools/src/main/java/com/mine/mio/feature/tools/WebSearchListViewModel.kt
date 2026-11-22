package com.mine.mio.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.model.WebSearchSettings
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class WebSearchListViewModel(private val repository: WebSearchSettingsRepository) : ViewModel() {
    val state: StateFlow<WebSearchSettings?> = repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun onRemove(id: String) {
        viewModelScope.launch { repository.remove(id) }
    }
}

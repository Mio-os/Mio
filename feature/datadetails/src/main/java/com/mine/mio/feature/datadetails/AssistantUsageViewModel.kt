package com.mine.mio.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.model.AssistantUsage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// 每个助手占用子页 VM：展示按助手聚合的占用列表
class AssistantUsageViewModel(
    private val storageRepo: StorageStatsRepository,
) : ViewModel() {

    private val _usages = MutableStateFlow<List<AssistantUsage>>(emptyList())
    val usages: StateFlow<List<AssistantUsage>> = _usages.asStateFlow()

    init {
        viewModelScope.launch {
            _usages.value = storageRepo.computeStats().assistantUsages
        }
    }
}
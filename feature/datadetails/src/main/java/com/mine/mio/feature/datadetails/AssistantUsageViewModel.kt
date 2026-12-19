package com.mine.mio.feature.datadetails

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.StorageStatsRepository
import com.mine.mio.core.model.AssistantUsage
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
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
            try {
                _usages.value = storageRepo.computeStats().assistantUsages
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("AssistantUsageVM", "加载助手存储占用失败", e)
            }
        }
    }
}
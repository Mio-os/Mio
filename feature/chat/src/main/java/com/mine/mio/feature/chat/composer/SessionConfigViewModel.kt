package com.mine.mio.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.FlowRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionConfigOwner
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RunMode
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorldBook
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

// 会话配置菜单及详情页的候选资产和配置操作。
internal class SessionConfigViewModel(
    private val configs: SessionConfigAccess,
    presetRepo: PresetRepository,
    private val worldBookRepo: WorldBookRepository,
    regexRepo: RegexGroupRepository,
    flowRepo: FlowRepository,
) : ViewModel() {

    // 预设头候选。
    val presets: StateFlow<List<TavernPreset>> = presetRepo.presets
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // 世界书候选（全局库，与助手绑定页同源）。
    fun worldBooks(assistantId: String): kotlinx.coroutines.flow.Flow<List<WorldBook>> = kotlinx.coroutines.flow.combine(
        worldBookRepo.globalWorldBooks, worldBookRepo.observePrivateForAssistant(assistantId),
    ) { global, owned -> global + owned }

    // 正则候选（全局库，与助手绑定页同源）。
    val regexScripts: StateFlow<List<RegexGroup>> = regexRepo.groupsWithCount
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val flows = flowRepo.flows.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun selectPreset(owner: SessionConfigOwner, presetId: String) =
        viewModelScope.launch { configs.selectPreset(owner, presetId) }

    fun selectWorldBook(owner: SessionConfigOwner, bookId: String) =
        viewModelScope.launch { configs.toggleWorldBook(owner, bookId) }

    fun clearWorldBook(owner: SessionConfigOwner) = viewModelScope.launch { configs.clearWorldBooks(owner) }

    fun selectRegex(owner: SessionConfigOwner, scriptId: String) =
        viewModelScope.launch { configs.toggleRegex(owner, scriptId) }

    fun clearRegex(owner: SessionConfigOwner) = viewModelScope.launch { configs.clearRegex(owner) }

    fun selectRunMode(owner: SessionConfigOwner, mode: RunMode) =
        viewModelScope.launch { configs.setRunMode(owner, mode) }

    fun selectFlow(owner: SessionConfigOwner, flowId: String) =
        viewModelScope.launch { configs.setFlow(owner, flowId) }

    fun selectCompressModel(owner: SessionConfigOwner, modelId: String) =
        viewModelScope.launch { configs.setCompressModel(owner, modelId) }

    fun setCompressPrecompact(owner: SessionConfigOwner, precompact: Boolean) =
        viewModelScope.launch { configs.setCompressPrecompact(owner, precompact) }

    fun setCompressTrigger(owner: SessionConfigOwner, percent: Int) =
        viewModelScope.launch { configs.setCompressTrigger(owner, percent) }

    fun setCompressKeep(owner: SessionConfigOwner, percent: Int) =
        viewModelScope.launch { configs.setCompressKeep(owner, percent) }

    fun setCompressRatio(owner: SessionConfigOwner, ratio: Int) =
        viewModelScope.launch { configs.setCompressRatio(owner, ratio) }

    fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keepPercent: Int) =
        viewModelScope.launch { configs.setCompressParams(owner, ratio, keepPercent) }
}

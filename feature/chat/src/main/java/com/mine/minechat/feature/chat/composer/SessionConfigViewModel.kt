package com.mine.minechat.feature.chat.composer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.FlowRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.model.toggleGroupBinding
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.session.SessionConfigAccess
import com.mine.minechat.core.domain.session.SessionConfigOwner
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RunMode
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.feature.chat.withCompressModel
import com.mine.minechat.feature.chat.withCompressParams
import com.mine.minechat.feature.chat.withFlowId
import com.mine.minechat.feature.chat.withRunMode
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

    private fun writeConfig(owner: SessionConfigOwner, transform: (SessionConfig) -> SessionConfig) {
        viewModelScope.launch { configs.update(owner, transform) }
    }

    fun selectPreset(owner: SessionConfigOwner, presetId: String) = writeConfig(owner) { it.copy(presetId = presetId) }

    fun selectWorldBook(owner: SessionConfigOwner, bookId: String) = writeConfig(owner) {
        it.copy(worldBookGroupIds = it.worldBookGroupIds.toggleGroupBinding(bookId, keepLast = true), worldBookEnabled = true)
    }

    fun clearWorldBook(owner: SessionConfigOwner) = writeConfig(owner) { it.copy(worldBookGroupIds = emptyList()) }

    fun selectRegex(owner: SessionConfigOwner, scriptId: String) = writeConfig(owner) {
        it.copy(regexGroupIds = it.regexGroupIds.toggleGroupBinding(scriptId, keepLast = true), regexEnabled = true)
    }

    fun clearRegex(owner: SessionConfigOwner) = writeConfig(owner) { it.copy(regexGroupIds = emptyList()) }

    fun selectRunMode(owner: SessionConfigOwner, mode: RunMode) = writeConfig(owner) { it.withRunMode(mode) }

    fun selectFlow(owner: SessionConfigOwner, flowId: String) = writeConfig(owner) { it.withFlowId(flowId) }

    fun selectCompressModel(owner: SessionConfigOwner, modelId: String) =
        writeConfig(owner) { it.withCompressModel(modelId) }

    fun setCompressParams(owner: SessionConfigOwner, ratio: Int, keepPercent: Int) =
        writeConfig(owner) { it.withCompressParams(ratio, keepPercent) }
}

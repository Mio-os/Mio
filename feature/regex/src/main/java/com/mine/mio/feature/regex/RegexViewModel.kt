package com.mine.mio.feature.regex

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.prompt.regex.StRegexMapper
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

// 显示正则脚本列表页 VM：组详情 / 助手级 / 全局库共用。
@OptIn(ExperimentalCoroutinesApi::class)
class RegexViewModel(
    private val regexRepo: RegexRepository,
    private val groupRepo: RegexGroupRepository,
) : ViewModel() {

    private data class Ownership(
        val ownerAssistantId: String? = null,
        val groupId: String? = null,
    )

    private val ownership = MutableStateFlow(Ownership())
    private val groupName = MutableStateFlow("")

    val uiState: StateFlow<RegexUiState> = combine(
        ownership.flatMapLatest { own ->
            val source = when {
                own.groupId != null -> regexRepo.observeByGroup(own.groupId)
                own.ownerAssistantId != null -> regexRepo.observeByOwner(own.ownerAssistantId)
                else -> regexRepo.globalScripts
            }
            source
                .catch { err ->
                    MineLog.w("RegexViewModel", "加载显示正则流失败: ${err.message}")
                    emit(emptyList())
                }
                .map { it to levelOf(own) }
        },
        groupName,
    ) { (scripts, level), name ->
        RegexUiState(scripts = scripts, level = level, groupName = name)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexUiState(loaded = false))

    fun load(ownerAssistantId: String?, groupId: String?) {
        ownership.value = Ownership(ownerAssistantId, groupId)
        if (groupId != null) {
            viewModelScope.launch { groupName.value = groupRepo.getById(groupId)?.name.orEmpty() }
        }
    }

    private fun levelOf(own: Ownership) = when {
        own.groupId != null -> RegexLevel.GROUP
        own.ownerAssistantId != null -> RegexLevel.ASSISTANT
        else -> RegexLevel.GLOBAL
    }

    private fun ownerScope() = when (levelOf(ownership.value)) {
        RegexLevel.ASSISTANT -> RegexScope.SCOPED
        RegexLevel.GROUP, RegexLevel.GLOBAL -> RegexScope.GLOBAL
    }

    fun onCreate(name: String, onCreated: (RegexScript) -> Unit = {}) = viewModelScope.launch {
        val own = ownership.value
        val script = RegexScript(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建脚本" },
            ownerAssistantId = own.ownerAssistantId,
            groupId = own.groupId,
            scope = ownerScope(),
            findRegex = "",
        )
        regexRepo.upsert(script)
        onCreated(script)
    }

    fun onImport(root: JsonElement, fallbackName: String) = viewModelScope.launch {
        val own = ownership.value
        StRegexMapper
            .mapMany(root, fallbackName.trim().ifBlank { "导入脚本" })
            .forEach { script ->
                regexRepo.upsert(
                    script.copy(
                        ownerAssistantId = own.ownerAssistantId,
                        groupId = own.groupId,
                        scope = ownerScope(),
                    ),
                )
            }
    }

    fun onToggleDisabled(id: String) = viewModelScope.launch {
        val script = uiState.value.scripts.firstOrNull { it.id == id } ?: return@launch
        regexRepo.upsert(script.copy(disabled = !script.disabled))
    }

    fun onDelete(id: String) = viewModelScope.launch { regexRepo.delete(id) }
}

package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class WebSearchSettingsViewModel(
    private val repository: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(WebSearchSettingsUiState())
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.settings.collect { settings ->
                mutableState.update { old ->
                    if (old.saved != null) old.copy(saved = settings)
                    else old.copy(saved = settings, draft = settings.active ?: old.draft)
                }
            }
        }
    }

    fun onSelect(engine: WebSearchEngine) {
        mutableState.update { it.copy(draft = it.saved?.connections?.get(engine) ?: WebSearchConnection(engine), status = null) }
    }

    fun onInput(value: String) {
        mutableState.update { s ->
            val draft = s.draft
            val next = if (draft.engine == WebSearchEngine.SEARXNG) draft.copy(instanceUrl = value) else draft.copy(apiKey = value)
            s.copy(draft = next, status = null)
        }
    }

    fun onSave() = runOperation { draft -> repository.save(draft, makeDefault = true); "已设为默认搜索服务" }

    fun onRemove() = runOperation { draft ->
        repository.remove(draft)
        onInput("")
        "已删除配置"
    }

    fun onTest() = runOperation { draft ->
        val response = search.search(draft, "Android Developers Kotlin", 1)
        response.error ?: response.results.firstOrNull()?.let { "搜索成功：${it.title}" } ?: "搜索成功，未返回结果"
    }

    private fun runOperation(operation: suspend (WebSearchConnection) -> String) {
        val current = mutableState.value
        if (current.busy || current.saved == null) return
        mutableState.update { it.copy(busy = true, status = null) }
        viewModelScope.launch {
            val status = try {
                operation(current.draft)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                "操作失败，请检查搜索服务配置"
            }
            mutableState.update { it.copy(busy = false, status = status) }
        }
    }
}

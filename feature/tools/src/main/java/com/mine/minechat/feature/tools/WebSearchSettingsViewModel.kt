package com.mine.minechat.feature.tools

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WebSearchRepository
import com.mine.minechat.core.domain.repository.WebSearchSettingsRepository
import com.mine.minechat.core.domain.tool.ToolCatalog
import com.mine.minechat.core.model.WebSearchConnection
import com.mine.minechat.core.model.WebSearchEngine
import com.mine.minechat.core.model.WebSearchService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

class WebSearchSettingsViewModel(
    private val repository: WebSearchSettingsRepository,
    private val search: WebSearchRepository,
    private val catalog: ToolCatalog,
) : ViewModel() {
    private val mutableState = MutableStateFlow(WebSearchSettingsUiState())
    val state = mutableState.asStateFlow()

    fun load(id: String?, engine: WebSearchEngine?) {
        if (!mutableState.value.loading) return
        viewModelScope.launch {
            val services = repository.settings.first().services
            val draft = if (id != null) services.firstOrNull { it.id == id } else engine?.let {
                val prefix = "${it.name.lowercase()}_search"
                val used = services.mapTo(hashSetOf()) { service -> service.toolName }
                val name = generateSequence(1) { n -> n + 1 }
                    .map { n -> if (n == 1) prefix else "${prefix}_$n" }
                    .first { candidate -> candidate !in used && catalog.findByName(candidate) == null }
                WebSearchService(UUID.randomUUID().toString(), name, "${it.label} 搜索", WebSearchConnection(it))
            }
            mutableState.value = WebSearchSettingsUiState(draft, id == null, loading = false)
        }
    }

    fun onEdit(transform: (WebSearchService) -> WebSearchService) {
        mutableState.update { old ->
            if (old.busy) old else old.copy(draft = old.draft?.let(transform), status = null)
        }
    }

    fun onSave() = runOperation { service, creating ->
        val clean = service.copy(toolName = service.toolName.trim(), displayName = service.displayName.trim())
        if (creating) require(catalog.findByName(clean.toolName) == null) { "工具标识符已存在" }
        repository.save(clean, creating)
        mutableState.update { it.copy(finished = true) }
        null
    }

    fun onSetEnabled(enabled: Boolean) {
        if (mutableState.value.creating) {
            onEdit { it.copy(enabled = enabled) }
            return
        }
        runOperation { service, _ ->
            repository.setServiceEnabled(service.id, enabled)
            mutableState.update { it.copy(draft = it.draft?.copy(enabled = enabled)) }
            null
        }
    }

    fun onTest() = runOperation { service, _ ->
        val response = search.search(service.connection, "Android Developers Kotlin", 1)
        response.error ?: response.results.firstOrNull()?.let { "搜索成功：${it.title}" } ?: "搜索成功，未返回结果"
    }

    private fun runOperation(action: suspend (WebSearchService, Boolean) -> String?) {
        val current = mutableState.value
        val draft = current.draft ?: return
        if (current.busy) return
        mutableState.update { it.copy(busy = true, status = null) }
        viewModelScope.launch {
            val status = try {
                action(draft, current.creating)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                e.message ?: "请检查搜索服务配置"
            } catch (_: Exception) {
                "操作失败，请检查搜索服务配置"
            }
            mutableState.update { it.copy(busy = false, status = status) }
        }
    }
}

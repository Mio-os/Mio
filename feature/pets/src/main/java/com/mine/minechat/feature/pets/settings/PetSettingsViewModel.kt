package com.mine.minechat.feature.pets.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PetSettingsRepository
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.model
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class PetSettingsViewModel(
    private val configuration: PetConfiguration,
    private val preferences: PetSettingsRepository,
) : ViewModel() {
    private val editing = MutableStateFlow(PetSettingsUiState())
    val state = combine(configuration.catalog, editing) { catalog, edit ->
        val existing = catalog.settings.binding
        val saved = if (catalog.loaded) PetSettingsDraft(catalog.model?.path, existing?.assistantId, existing?.sessionId) else null
        edit.copy(catalog = catalog, draft = edit.draft ?: saved)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PetSettingsUiState())

    fun selectModel(path: String) = changeDraft { it.copy(modelPath = path) }
    fun selectAssistant(id: String) = changeDraft { it.selectAssistant(id) }
    fun selectSession(id: String?) = changeDraft { it.copy(sessionId = id) }

    private fun changeDraft(transform: (PetSettingsDraft) -> PetSettingsDraft) {
        editing.update { edit ->
            if (edit.busy) edit else edit.copy(draft = (edit.draft ?: state.value.draft)?.let(transform), error = null)
        }
    }

    fun import(uri: Uri) {
        if (editing.value.busy) return
        editing.update { it.copy(importing = true, error = null) }
        viewModelScope.launch {
            try {
                configuration.import(uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("模型导入失败", e)
            } finally {
                editing.update { it.copy(importing = false) }
            }
        }
    }

    fun save() {
        val current = state.value
        val binding = current.binding ?: return
        val model = current.model ?: return
        if (!current.canSave || editing.value.busy) return
        editing.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                preferences.bind(binding, model.path)
                editing.update { it.copy(draft = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("无法保存桌宠绑定", e)
            } finally {
                editing.update { it.copy(saving = false) }
            }
        }
    }

    private fun showError(label: String, error: Exception) {
        MineLog.w("Pets", label, error)
        editing.update { it.copy(error = error.message?.let { message -> "$label · $message" } ?: label) }
    }
}

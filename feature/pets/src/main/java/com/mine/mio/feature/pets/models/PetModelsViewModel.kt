package com.mine.mio.feature.pets.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.pets.pack.PetPackEntry
import com.mine.mio.feature.pets.PetConfiguration
import com.mine.mio.feature.pets.model
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class PetModelsUiState(
    val models: List<PetPackEntry> = emptyList(),
    val selected: PetPackEntry? = null,
    val loaded: Boolean = false,
    val importing: Boolean = false,
    val switchingId: String? = null,
    val error: String? = null,
)

internal class PetModelsViewModel(private val configuration: PetConfiguration) : ViewModel() {
    private val operation = MutableStateFlow(PetModelsUiState())
    val state = combine(configuration.catalog, operation) { catalog, action ->
        action.copy(models = catalog.models, selected = catalog.model, loaded = catalog.loaded)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PetModelsUiState())

    fun import(uri: Uri) = runImport("动画包导入失败") { configuration.import(uri) }

    fun use(pack: PetPackEntry) {
        if (operation.value.switchingId != null || operation.value.importing) return
        if (state.value.selected?.id == pack.id) return
        operation.update { it.copy(switchingId = pack.id, error = null) }
        configuration.scope.launch {
            try {
                configuration.use(pack)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("Pets", "无法切换该动画包", e)
                operation.update { it.copy(error = e.message?.let { m -> "无法切换该动画包 · $m" } ?: "无法切换该动画包") }
            } finally {
                operation.update { it.copy(switchingId = null) }
            }
        }
    }

    fun delete(pack: PetPackEntry) = runImport("动画包删除失败") { configuration.delete(pack) }

    private fun runImport(label: String, action: suspend () -> Unit) {
        if (operation.value.importing || operation.value.switchingId != null) return
        operation.update { it.copy(importing = true, error = null) }
        configuration.scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("Pets", label, e)
                operation.update { it.copy(error = e.message?.let { m -> "$label · $m" } ?: label) }
            } finally {
                operation.update { it.copy(importing = false) }
            }
        }
    }
}

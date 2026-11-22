package com.mine.minechat.feature.pets.models

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.feature.pets.PetConfiguration
import com.mine.minechat.feature.pets.model
import com.mine.minechat.feature.pets.model.PetModelEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class PetModelsUiState(
    val models: List<PetModelEntry> = emptyList(),
    val selected: PetModelEntry? = null,
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
)

internal class PetModelsViewModel(private val configuration: PetConfiguration) : ViewModel() {
    private val operation = MutableStateFlow(PetModelsUiState())
    val state = combine(configuration.catalog, operation) { catalog, action ->
        action.copy(models = catalog.models, selected = catalog.model, loaded = catalog.loaded)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PetModelsUiState())

    fun import(uri: Uri) = runAction("模型导入失败") { configuration.import(uri) }
    fun use(model: PetModelEntry) = runAction("无法使用该模型") { configuration.use(model) }
    fun delete(model: PetModelEntry) = runAction("模型删除失败") { configuration.delete(model) }

    private fun runAction(label: String, action: suspend () -> Unit) {
        if (operation.value.busy) return
        operation.value = PetModelsUiState(busy = true)
        configuration.scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MineLog.w("Pets", label, e)
                operation.update { it.copy(error = e.message?.let { message -> "$label · $message" } ?: label) }
            } finally {
                operation.update { it.copy(busy = false) }
            }
        }
    }
}

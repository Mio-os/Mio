package com.mine.mio.feature.preset

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.prompt.preset.StPresetExporter
import com.mine.mio.core.domain.prompt.preset.StPresetMapper
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import com.mine.mio.core.model.log.MineLog
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

// 预设列表 VM：列表流 + 新建/导入/复制/导出/删除等预设级操作（纯提示词骨架，不再夹带正则脚本）；全协程写/读受控兜底。
class PresetViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    val uiState: StateFlow<PresetUiState> = repository.presets
        .catch { err ->
            MineLog.w(TAG, "加载预设列表流失败: ${err.message}", err)
            emit(emptyList())
        }
        .map { list ->
            PresetUiState(
                presets = list.map { PresetListItem(id = it.id, name = it.name) },
                fullPresets = list,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PresetUiState(loaded = false))

    private fun notifyError(message: String) {
        _events.tryEmit(AppSnackbarNotice(message, AppSnackbarType.Error))
    }

    fun onCreate(name: String) = viewModelScope.launch {
        val preset = DefaultPresetFactory.create().copy(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建预设" },
        )
        guardedPresetCall(TAG, "onCreate preset", { e ->
            notifyError(formatPresetError(e, "新建预设失败"))
        }) {
            repository.upsert(preset)
        }
    }

    fun onImport(root: JsonElement, fileName: String?, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = guardedPresetCall(TAG, "onImport preset", { false }) {
            val fileBaseName = fileName?.substringBeforeLast(".")?.trim().orEmpty()
            val newId = UUID.randomUUID().toString()
            val preset = StPresetMapper.map(root, newId)
            val name = preset.name.trim().ifBlank { fileBaseName.ifBlank { "导入预设" } }
            repository.upsert(preset.copy(name = name))
            true
        }
        onResult(ok)
    }

    fun onCopy(id: String) = viewModelScope.launch {
        guardedPresetCall(TAG, "onCopy preset(id=$id)", { e ->
            notifyError(formatPresetError(e, "复制预设失败"))
        }) {
            val full = repository.getById(id) ?: return@guardedPresetCall
            val newId = UUID.randomUUID().toString()
            repository.upsert(
                full.copy(
                    id = newId,
                    name = "${full.name} (副本)",
                ),
            )
        }
    }

    private val pendingExportJson = AtomicReference<String?>(null)

    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val fileName = guardedPresetCall(TAG, "onExport preset(id=$id)", { e ->
            notifyError(formatPresetError(e, "导出预设失败"))
            null
        }) {
            val full = repository.getById(id) ?: return@guardedPresetCall null
            pendingExportJson.set(StPresetExporter.toPrettyJson(full))
            "${full.name}.json"
        } ?: return@launch
        onReady(fileName)
    }

    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson.getAndSet(null) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
            true
        } catch (e: Exception) {
            MineLog.w(TAG, "write preset export failed: uri=$uri", e)
            false
        }
    }

    fun onDelete(id: String) {
        if (id in BUILTIN_PRESET_IDS) return
        viewModelScope.launch {
            guardedPresetCall(TAG, "onDelete preset(id=$id)", { e ->
                notifyError(formatPresetError(e, "删除预设失败"))
            }) {
                repository.delete(id)
            }
        }
    }

    private companion object {
        const val TAG = "PresetViewModel"
    }
}

package com.mine.mio.feature.preset

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.prompt.preset.StPresetExporter
import com.mine.mio.core.domain.prompt.preset.StPresetMapper
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.model.BUILTIN_PRESET_IDS
import java.util.UUID
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

// 预设列表 VM：列表流 + 新建/导入/复制/导出/删除等预设级操作（纯提示词骨架，不再夹带正则脚本）。
class PresetViewModel(
    private val repository: PresetRepository,
) : ViewModel() {

    val uiState: StateFlow<PresetUiState> = repository.presets
        .map { list ->
            PresetUiState(
                presets = list.map { PresetListItem(id = it.id, name = it.name) },
                fullPresets = list,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PresetUiState(loaded = false))

    fun onCreate(name: String) = viewModelScope.launch {
        val preset = DefaultPresetFactory.create().copy(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建预设" },
        )
        repository.upsert(preset)
    }

    fun onImport(root: JsonElement, fileName: String?, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = runCatching {
            val fileBaseName = fileName?.substringBeforeLast(".")?.trim().orEmpty()
            val newId = UUID.randomUUID().toString()
            val preset = StPresetMapper.map(root, newId)
            val name = preset.name.trim().ifBlank { fileBaseName.ifBlank { "导入预设" } }
            repository.upsert(preset.copy(name = name))
        }.isSuccess
        onResult(ok)
    }

    fun onCopy(id: String) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        val newId = UUID.randomUUID().toString()
        repository.upsert(
            full.copy(
                id = newId,
                name = "${full.name} (副本)",
            ),
        )
    }

    private var pendingExportJson: String? = null

    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        pendingExportJson = StPresetExporter.toPrettyJson(full)
        onReady("${full.name}.json")
    }

    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    fun onDelete(id: String) {
        if (id in BUILTIN_PRESET_IDS) return
        viewModelScope.launch { repository.delete(id) }
    }
}

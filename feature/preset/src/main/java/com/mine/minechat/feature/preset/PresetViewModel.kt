package com.mine.minechat.feature.preset

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.prompt.preset.StPresetExporter
import com.mine.minechat.core.domain.prompt.preset.StPresetMapper
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.model.BUILTIN_PRESET_IDS
import com.mine.minechat.core.model.RegexScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.util.UUID

// 预设列表 VM：列表流 + 新建/导入/复制/导出/删除等预设级操作
class PresetViewModel(
    private val repository: PresetRepository,
    private val regexRepository: RegexRepository,
) : ViewModel() {

    val uiState: StateFlow<PresetUiState> = repository.presets
        .map { list ->
            PresetUiState(
                presets = list.map { PresetListItem(id = it.id, name = it.name) },
                fullPresets = list,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PresetUiState())

    // 新建预设：默认 12 项结构 + 自定义名落库
    fun onCreate(name: String) = viewModelScope.launch {
        val preset = DefaultPresetFactory.create().copy(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建预设" },
        )
        repository.upsert(preset)
    }

    // 导入 ST 预设 JSON：映射落库 + 内置正则随行；命名回落 根name→文件名→「导入预设」
    fun onImport(root: JsonElement, fileName: String?, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = runCatching {
            val fileBaseName = fileName?.substringBeforeLast(".")?.trim().orEmpty()
            val newId = UUID.randomUUID().toString()
            val preset = StPresetMapper.map(root, newId)
            val name = preset.name.trim().ifBlank { fileBaseName.ifBlank { "导入预设" } }
            repository.upsert(preset.copy(name = name))
            StRegexMapper.mapPresetBuiltIn(root, "预设正则").forEach { script ->
                regexRepository.upsert(script.copy(presetId = newId, scope = RegexScope.PRESET))
            }
        }.isSuccess
        onResult(ok)
    }

    // 复制预设：整组聚合换新 id 落库，内置正则随行
    fun onCopy(id: String) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        val newId = UUID.randomUUID().toString()
        repository.upsert(
            full.copy(
                id = newId,
                name = "${full.name} (副本)",
                regexGroupIds = emptyList(),
            ),
        )
        regexRepository.getByPreset(id).forEach { script ->
            regexRepository.upsert(script.copy(id = UUID.randomUUID().toString(), presetId = newId))
        }
    }

    // 导出暂存：序列化好的 ST preset JSON 文本——放 VM 字段以跨 Activity 重建存活
    private var pendingExportJson: String? = null

    // 导出第一段：整组聚合 + 内置正则序列化暂存，回传文件名供 Screen 拉起 SAF 选择器
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        val builtInRegex = regexRepository.getByPreset(id)
        pendingExportJson = StPresetExporter.toPrettyJson(full, builtInRegex)
        onReady("${full.name}.json")
    }

    // 导出第二段（SAF 回调）：取出暂存 JSON 写入用户选定 Uri
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    // 删除预设（级联明细 + 内置正则）；内置预设静默拒
    fun onDelete(id: String) {
        if (id in BUILTIN_PRESET_IDS) return
        viewModelScope.launch { repository.delete(id) }
    }
}

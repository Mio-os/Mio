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
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.RegexScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.util.UUID

/**
 * 预设列表 VM：全局唯一入口（无助手级维度），列表流仅头字段。
 * 新建 = DefaultPresetFactory 的 12 项默认结构播种（对齐 MR createPreset，新 UUID + 自定义名），建完即可直接组装。
 * 内置正则（regex_scripts 表 preset_id 行）随导入/复制/导出三条链路整组联动，
 * 删除由外键级联兜底（PresetRepository.delete）。
 */
class PresetViewModel(
    private val repository: PresetRepository,
    private val regexRepository: RegexRepository,
) : ViewModel() {

    val uiState: StateFlow<PresetUiState> = repository.presets
        .map { list ->
            PresetUiState(
                presets = list.map { PresetListItem(id = it.id, name = it.name) },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PresetUiState())

    /** 新建预设：默认 12 项结构 + 自定义名落库；名称留空回落「新建预设」（对齐 MR）。 */
    fun onCreate(name: String) = viewModelScope.launch {
        val preset = DefaultPresetFactory.create().copy(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建预设" },
        )
        repository.upsert(preset)
    }

    /**
     * 导入 ST 预设 JSON（Screen 已完成文件读取/解析并带出显示名；读取/解析失败在
     * 弹窗宿主处回调提示，不进此方法）。映射/落库包 runCatching：非对象根（数组/纯字符串
     * 的 JSON 文件同样能通过宿主 parseToJsonElement）在 jsonObject 处直接抛——不崩协程，
     * 经 [onResult] 回 false 交 Screen 提示条告知失败。
     * 命名三级回落对齐 MR CharacterImportService.importPresets：根 name → 文件基名（去扩展名）
     * → 「导入预设」——ST 原生导出文件不内嵌根 name，名字在文件名里（如「浴室.json」→「浴室」）。
     * 内置正则（extensions.regex_scripts，ST 预设的存放处）逐条落为 preset_id 行——
     * MR 同款双键兼容与回落名在 StRegexMapper.mapPresetBuiltIn 内。
     */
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

    /**
     * 复制预设：整组聚合（头 + 全部明细）换新 id 落库，名称加「(副本)」后缀（对齐 MR）；
     * 内置正则随行——逐条新发脚本 id + 外键指向新预设。
     */
    fun onCopy(id: String) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        val newId = UUID.randomUUID().toString()
        repository.upsert(
            full.copy(
                id = newId,
                name = "${full.name} (副本)",
            ),
        )
        regexRepository.getByPreset(id).forEach { script ->
            regexRepository.upsert(script.copy(id = UUID.randomUUID().toString(), presetId = newId))
        }
    }

    /**
     * 导出暂存：序列化好的 ST preset JSON 文本。放 VM 字段而非 Screen remember——
     * SAF 文件选择器（CreateDocument）是独立 Activity，宿主页在后台被系统销毁重建后
     * remember 归零，回调拿到 null 便跳过写入 → 用户得到 0 字节空文件（原缺陷根因）；
     * VM 随导航条目存活，跨 Activity 重建不丢。
     */
    private var pendingExportJson: String? = null

    /**
     * 导出第一段：取整组聚合 + 内置正则序列化为 ST preset JSON 文本（extensions.regex_scripts
     * 回写，往返无损），暂存 [pendingExportJson]，文件名回传 Screen 拉起 SAF 选择器。
     */
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val full = repository.getById(id) ?: return@launch
        val builtInRegex = regexRepository.getByPreset(id)
        pendingExportJson = StPresetExporter.toPrettyJson(full, builtInRegex)
        onReady("${full.name}.json")
    }

    /**
     * 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
     * 返回 false = 无暂存 / 输出流打不开；写入抛异常原样上抛——由 Screen 捕获并
     * Snackbar 提示（不再静默吞错留下无反馈的空文件）。
     */
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    /** 删除预设（级联明细 + 内置正则）。内置默认预设三道防线：本兜底静默拒 + UI 无删除入口（PresetActionSheet）+ 仓储层可读错误。 */
    fun onDelete(id: String) {
        if (id == BUILTIN_PRESET_ID) return
        viewModelScope.launch { repository.delete(id) }
    }
}

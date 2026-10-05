package com.mine.minechat.feature.regex

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.prompt.regex.StRegexMapper
import com.mine.minechat.core.domain.prompt.regex.StRegexWriter
import com.mine.minechat.core.model.RegexScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 全局正则组列表页 VM：组制仅存在于全局级（助手 / 预设级正则跟宿主走，扁平列表）。
 * 新建组留空名回落「新正则组」并进组详情续建脚本；多选导入 = 建一个组收全部
 * 选中文件解析出的脚本（每个文件可为单脚本或 {scripts:[...]} 数组，StRegexMapper 通吃）。
 */
class RegexGroupViewModel(
    private val groupRepo: RegexGroupRepository,
    private val regexRepo: RegexRepository,
) : ViewModel() {

    val uiState: StateFlow<RegexGroupUiState> = groupRepo.groupsWithCount
        .map { RegexGroupUiState(groups = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexGroupUiState())

    /** 新建空组（名称留空回落「新正则组」），onCreated 回传新组 id 供进组详情。 */
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val id = groupRepo.create(name.trim().ifBlank { DEFAULT_GROUP_NAME })
        onCreated(id)
    }

    /** 重命名组（留空回落「新正则组」，与新建同默认名）。 */
    fun onRename(id: String, name: String) = viewModelScope.launch {
        groupRepo.rename(id, name.trim().ifBlank { DEFAULT_GROUP_NAME })
    }

    /** 删组（组内脚本同生共死，仓库层事务级联删除）。 */
    fun onDelete(id: String) = viewModelScope.launch { groupRepo.delete(id) }

    /**
     * 导出暂存：序列化好的整组正则 JSON 文本。放 VM 字段而非 Screen remember——
     * SAF 文件选择器（CreateDocument）是独立 Activity，宿主页在后台被销毁重建后
     * remember 归零 → 0 字节空文件（预设导出原缺陷同款根因）；VM 随导航条目存活。
     */
    private var pendingExportJson: String? = null

    private val prettyJson = Json { prettyPrint = true }

    /**
     * 导出第一段（整组一文件，2026-10-02 D2 决议：单脚本不设导出口）：
     * 组名 + 组内全部脚本（仓库无 suspend 取数口，observeByGroup().first() 一次性观察），
     * 经 [StRegexWriter] 序列化为 `{regex_scripts:[...]}` 根键面——与「多选导入建组」
     * 的 [StRegexMapper.mapMany] 读取面同款，往返无损；暂存 [pendingExportJson]，
     * 文件名回传 Screen 拉起 SAF 选择器。
     */
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val group = groupRepo.getById(id) ?: return@launch
        val scripts = regexRepo.observeByGroup(id).first()
        val bundle = buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(scripts)) }
        pendingExportJson = prettyJson.encodeToString(JsonObject.serializer(), bundle)
        onReady("${group.name}.json")
    }

    /**
     * 导出第二段（SAF 回调）：取出暂存 JSON（即取即清）写入用户选定 Uri。
     * 返回 false = 无暂存 / 输出流打不开；写入抛异常原样上抛——由 Screen 捕获并提示条告知。
     */
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    /**
     * 多选导入：建一个组收 [roots]（Host 已解析成功的文件）里的全部脚本。
     * 全部文件解析失败（[roots] 空）不建空组；[failedFiles] 由 Host 统计随结果回传，
     * onResult(导入脚本数, 失败文件数) 供 Screen 弹提示条。
     */
    fun onImport(
        roots: List<JsonElement>,
        name: String,
        failedFiles: Int,
        onResult: (imported: Int, failedFiles: Int) -> Unit = { _, _ -> },
    ) = viewModelScope.launch {
        if (roots.isEmpty()) {
            onResult(0, failedFiles)
            return@launch
        }
        val groupId = groupRepo.create(name.trim().ifBlank { DEFAULT_GROUP_NAME })
        var imported = 0
        roots.forEach { root ->
            StRegexMapper.mapMany(root, "导入脚本").forEach { script ->
                regexRepo.upsert(script.copy(groupId = groupId, scope = RegexScope.GLOBAL))
                imported++
            }
        }
        onResult(imported, failedFiles)
    }

    private companion object {
        /** 组默认名（新建 / 导入 / 重命名留空统一回落，产品定名）。 */
        const val DEFAULT_GROUP_NAME = "新正则组"
    }
}

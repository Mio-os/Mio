package com.mine.minechat.feature.regex

import kotlinx.coroutines.CancellationException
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

// 全局正则组列表页 VM：新建 / 重命名 / 导入建组 / 整组导出与删除
class RegexGroupViewModel(
    private val groupRepo: RegexGroupRepository,
    private val regexRepo: RegexRepository,
) : ViewModel() {

    val uiState: StateFlow<RegexGroupUiState> = groupRepo.groupsWithCount
        .map { groups -> groups.filter { it.ownerAssistantId == null } }
        .map { RegexGroupUiState(groups = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexGroupUiState())

    // 新建空组，onCreated 回传新组 id 供进组详情
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val id = groupRepo.create(name.trim().ifBlank { DEFAULT_GROUP_NAME })
        onCreated(id)
    }

    // 重命名组（留空回落默认名）
    fun onRename(id: String, name: String) = viewModelScope.launch {
        groupRepo.rename(id, name.trim().ifBlank { DEFAULT_GROUP_NAME })
    }

    // 删组（级联删组内脚本）
    fun onDelete(id: String) = viewModelScope.launch { groupRepo.delete(id) }

    // 导出暂存的整组 JSON；SAF 选择器期间页面可能重建，故放 VM 而非 remember
    private var pendingExportJson: String? = null

    private val prettyJson = Json { prettyPrint = true }

    // 导出第一段：序列化整组脚本暂存，文件名回传 Screen 拉起 SAF 选择器
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val group = groupRepo.getById(id) ?: return@launch
        val scripts = regexRepo.observeByGroup(id).first()
        val bundle = buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(scripts)) }
        pendingExportJson = prettyJson.encodeToString(JsonObject.serializer(), bundle)
        onReady("${group.name}.json")
    }

    // 导出第二段（SAF 回调）：暂存 JSON 写入选定 Uri；false = 无暂存或流打不开
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    fun onImport(
        roots: List<JsonElement>,
        name: String,
        failedFiles: Int,
        onResult: (imported: Int, failedFiles: Int) -> Unit = { _, _ -> },
    ) = viewModelScope.launch {
        val scriptsByFile = roots.filterIsInstance<JsonObject>()
            .map { StRegexMapper.mapMany(it, "导入脚本") }
            .filter { it.isNotEmpty() }
        var failed = failedFiles + roots.size - scriptsByFile.size
        if (scriptsByFile.isEmpty()) {
            onResult(0, failed)
            return@launch
        }
        val groupId = try {
            groupRepo.create(name.trim().ifBlank { DEFAULT_GROUP_NAME })
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            onResult(0, failed + scriptsByFile.size)
            return@launch
        }
        var imported = 0
        for (scripts in scriptsByFile) {
            try {
                for (script in scripts) {
                    regexRepo.upsert(script.copy(groupId = groupId, scope = RegexScope.GLOBAL))
                    imported++
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                failed++
            }
        }
        onResult(imported, failed)
    }

    private companion object {
        // 组默认名（留空统一回落）
        const val DEFAULT_GROUP_NAME = "新正则组"
    }
}

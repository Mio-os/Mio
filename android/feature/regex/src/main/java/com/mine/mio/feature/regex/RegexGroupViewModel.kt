package com.mine.mio.feature.regex

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.designsystem.component.AppSnackbarNotice
import com.mine.mio.core.designsystem.component.AppSnackbarType
import com.mine.mio.core.domain.prompt.regex.RegexEngine
import com.mine.mio.core.domain.prompt.regex.StRegexMapper
import com.mine.mio.core.domain.prompt.regex.StRegexWriter
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 全局正则组列表页 VM：新建 / 重命名 / 导入建组 / 整组导出与删除；全写/读协程受控兜底。
class RegexGroupViewModel(
    private val groupRepo: RegexGroupRepository,
    private val regexRepo: RegexRepository,
) : ViewModel() {

    private val _events = MutableSharedFlow<AppSnackbarNotice>(extraBufferCapacity = 4)
    val events: SharedFlow<AppSnackbarNotice> = _events.asSharedFlow()

    val uiState: StateFlow<RegexGroupUiState> = groupRepo.groupsWithCount
        .catch { err ->
            MineLog.w(TAG, "加载显示正则组流失败: ${err.message}", err)
            emit(emptyList())
        }
        .map { groups -> groups.filter { it.ownerAssistantId == null } }
        .map { RegexGroupUiState(groups = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RegexGroupUiState(loaded = false))

    private fun notifyError(message: String) {
        _events.tryEmit(AppSnackbarNotice(message, AppSnackbarType.Error))
    }

    // 新建空组，onCreated 回传新组 id 供进组详情
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val id = guardedRegexCall(TAG, "onCreate group", { e ->
            notifyError(formatRegexError(e, "新建正则组失败"))
            null
        }) {
            groupRepo.create(name.trim().ifBlank { DEFAULT_GROUP_NAME })
        } ?: return@launch
        onCreated(id)
    }

    // 重命名组（留空回落默认名）
    fun onRename(id: String, name: String) = viewModelScope.launch {
        guardedRegexCall(TAG, "onRename group(id=$id)", { e ->
            notifyError(formatRegexError(e, "重命名正则组失败"))
        }) {
            groupRepo.rename(id, name.trim().ifBlank { DEFAULT_GROUP_NAME })
        }
    }

    // 删组（级联删组内脚本）
    fun onDelete(id: String) = viewModelScope.launch {
        guardedRegexCall(TAG, "onDelete group(id=$id)", { e ->
            notifyError(formatRegexError(e, "删除正则组失败"))
        }) {
            groupRepo.delete(id)
        }
    }

    // 导出暂存的整组 JSON；SAF 选择器期间页面可能重建，故放 VM 而非 remember；跨 IO 线程读写用原子引用
    private val pendingExportJson = AtomicReference<String?>(null)

    private val prettyJson = Json { prettyPrint = true }

    // 导出第一段：序列化整组脚本暂存，文件名回传 Screen 拉起 SAF 选择器
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val fileName = guardedRegexCall(TAG, "onExport group(id=$id)", { e ->
            notifyError(formatRegexError(e, "导出正则组失败"))
            null
        }) {
            val group = groupRepo.getById(id) ?: return@guardedRegexCall null
            val scripts = regexRepo.observeByGroup(id).first()
            val bundle = buildJsonObject { put("regex_scripts", StRegexWriter.toJsonArray(scripts)) }
            pendingExportJson.set(prettyJson.encodeToString(JsonObject.serializer(), bundle))
            "${group.name}.json"
        } ?: return@launch
        onReady(fileName)
    }

    // 导出第二段（SAF 回调）：暂存 JSON 写入选定 Uri；false = 无暂存、流打不开或写入失败
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson.getAndSet(null) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
            true
        } catch (e: Exception) {
            MineLog.w(TAG, "write regex group export failed: uri=$uri", e)
            false
        }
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
            MineLog.w(TAG, "onImport create group failed", failure)
            onResult(0, failed + scriptsByFile.size)
            return@launch
        }
        var imported = 0
        for (scripts in scriptsByFile) {
            try {
                for (script in scripts) {
                    val normalized = script.copy(
                        name = script.name.trim().ifBlank { "导入脚本" },
                        groupId = groupId,
                        scope = RegexScope.GLOBAL,
                    )
                    val validationErr = RegexEngine.validatePattern(normalized.findRegex)
                    if (validationErr != null) {
                        MineLog.w(TAG, "onImport skipped invalid regex: name=${normalized.name}, reason=$validationErr")
                        failed++
                        continue
                    }
                    regexRepo.upsert(normalized)
                    imported++
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                MineLog.w(TAG, "onImport upsert script failed: groupId=$groupId", failure)
                failed++
            }
        }
        onResult(imported, failed)
    }

    private companion object {
        const val TAG = "RegexGroupViewModel"
        // 组默认名（留空统一回落）
        const val DEFAULT_GROUP_NAME = "新正则组"
    }
}

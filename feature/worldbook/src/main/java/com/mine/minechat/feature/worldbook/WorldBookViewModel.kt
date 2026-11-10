package com.mine.minechat.feature.worldbook

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.prompt.worldbook.StLorebookMapper
import com.mine.minechat.core.domain.prompt.worldbook.StLorebookWriter
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import java.util.UUID

// 全局世界书列表页 VM：负责列表状态与新建/导入/导出/删除。
// 书级总开关已退役，用不用由助手绑定关系决定。
class WorldBookViewModel(
    private val worldBookRepo: WorldBookRepository,
) : ViewModel() {

    val uiState: StateFlow<WorldBookUiState> = worldBookRepo.globalWorldBooks
        .map { books ->
            WorldBookUiState(
                books = books.map { WorldBookListItem(id = it.id, name = it.name) },
                fullBooks = books,
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorldBookUiState())

    // 新建空书落库，onCreated 回传整书（详情页首帧兜底快照）。
    fun onCreate(name: String, onCreated: (WorldBook) -> Unit = {}) = viewModelScope.launch {
        val book = WorldBook(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建世界书" },
            entries = emptyList(),
        )
        worldBookRepo.upsert(book)
        onCreated(book)
    }

    // 导入 ST lorebook JSON 为全局共享书；失败经 onResult 回 false 由 Screen 提示。
    fun onImport(root: JsonElement, fallbackName: String, onResult: (Boolean) -> Unit) = viewModelScope.launch {
        val ok = runCatching {
            val book = StLorebookMapper.map(
                root,
                bookId = UUID.randomUUID().toString(),
                fallbackName = fallbackName.trim().ifBlank { "导入世界书" },
            )
            worldBookRepo.upsert(book)
        }.isSuccess
        onResult(ok)
    }

    // 导出暂存的 lorebook JSON 文本；放 VM 字段以跨 SAF 选择器的页面重建存活。
    private var pendingExportJson: String? = null

    // 导出第一段：整书序列化暂存，回传文件名供 Screen 拉起 SAF 选择器。
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val book = worldBookRepo.getById(id) ?: return@launch
        pendingExportJson = StLorebookWriter.toPrettyJson(book)
        onReady("${book.name}.json")
    }

    // 导出第二段（SAF 回调）：取出暂存 JSON 写入用户选定 Uri，返回 false 表示无暂存或流打不开。
    fun writePendingExport(resolver: ContentResolver, uri: Uri): Boolean {
        val json = pendingExportJson ?: return false
        pendingExportJson = null
        resolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) } ?: return false
        return true
    }

    // 删除（级联书内条目与助手引用）。
    fun onDelete(id: String) = viewModelScope.launch { worldBookRepo.delete(id) }
}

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

/**
 * 全局世界书列表页 VM（助手级为单内置书——导航层 ensurePrivateBook 后直达详情，不经本页）。
 * 书级总开关已退役：新建 / 导入的书不再暴露启停，用不用由助手绑定关系决定。
 */
class WorldBookViewModel(
    private val worldBookRepo: WorldBookRepository,
) : ViewModel() {

    val uiState: StateFlow<WorldBookUiState> = worldBookRepo.globalWorldBooks
        .map { books ->
            WorldBookUiState(books = books.map { WorldBookListItem(id = it.id, name = it.name) })
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorldBookUiState())

    /** 新建空书落库（名称留空回落「新建世界书」，对齐 MR），onCreated 回传新 id 供跳转详情。 */
    fun onCreate(name: String, onCreated: (String) -> Unit = {}) = viewModelScope.launch {
        val newId = UUID.randomUUID().toString()
        worldBookRepo.upsert(
            WorldBook(
                id = newId,
                name = name.trim().ifBlank { "新建世界书" },
                entries = emptyList(),
            )
        )
        onCreated(newId)
    }

    /**
     * 导入 ST lorebook JSON（Screen 已完成文件读取与 JsonElement 解析；读取/解析失败在
     * 弹窗宿主处回调提示，不进此方法）。映射/落库包 runCatching：非对象根（数组/纯字符串
     * 的 JSON）在 jsonObject 处直接抛——不崩协程，经 [onResult] 回 false 交 Screen
     * 提示条告知失败。导成全局共享书（owner 默认 null）。
     */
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

    /**
     * 导出暂存：序列化好的独立 lorebook JSON 文本。放 VM 字段而非 Screen remember——
     * SAF 文件选择器（CreateDocument）是独立 Activity，宿主页在后台被销毁重建后
     * remember 归零 → 0 字节空文件（预设导出原缺陷同款根因）；VM 随导航条目存活。
     */
    private var pendingExportJson: String? = null

    /**
     * 导出第一段：取整书聚合（列表流只有书头，必须 getById 取全量条目）经
     * [StLorebookWriter] 序列化为独立 lorebook 面（往返无损），暂存 [pendingExportJson]，
     * 文件名回传 Screen 拉起 SAF 选择器。
     */
    fun onExport(id: String, onReady: (fileName: String) -> Unit) = viewModelScope.launch {
        val book = worldBookRepo.getById(id) ?: return@launch
        pendingExportJson = StLorebookWriter.toPrettyJson(book)
        onReady("${book.name}.json")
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

    /** 删除（级联书内条目 + 助手引用）。 */
    fun onDelete(id: String) = viewModelScope.launch { worldBookRepo.delete(id) }
}

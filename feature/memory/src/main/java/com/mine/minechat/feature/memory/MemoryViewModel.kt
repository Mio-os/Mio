package com.mine.minechat.feature.memory

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 设置页·全局记忆 VM：一条全局文件流（UI 按 category 列分两栏页签）——
 * tab0 用户画像 = PROFILE；tab1 综合记忆 = COMPREHENSIVE。沉淀 = 全局路手动档；导出 = 全库 zip（SAF 落盘）。
 */
class MemoryViewModel(
    private val memoryRepo: MemoryRepository,
    private val scheduler: MemoryConsolidationScheduler,
) : ViewModel() {

    val files: StateFlow<List<MemoryFile>> = memoryRepo.filesFlow(MemoryScope.global())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val consolidationStatus: StateFlow<MemoryConsolidationStatus> =
        scheduler.statusFlow(MemoryScope.global())
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MemoryConsolidationStatus())

    /** 沉淀历史（这条全局路的持久 run 列表，历史弹窗消费）。 */
    val runs: StateFlow<List<MemoryConsolidationRun>> = memoryRepo.runsFlow(MemoryScope.global())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _tab = MutableStateFlow(0)
    val tab: StateFlow<Int> = _tab.asStateFlow()

    /** 一次性提示（新建重名 / 导出结果），UI 消费后清空。 */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun onTabSelect(index: Int) {
        _tab.value = index
    }

    /** 手动沉淀（全局路手动档：全库整理）。 */
    fun organize() {
        viewModelScope.launch { scheduler.organize(MemoryScope.global()) }
    }

    /** 清空沉淀历史（只清历史行，不动记忆本体）。 */
    fun clearHistory() {
        viewModelScope.launch { memoryRepo.clearRuns(MemoryScope.global()) }
    }

    /** 当前页签对应的栏。 */
    private val tabCategory: MemoryCategory
        get() = if (_tab.value == 0) MemoryCategory.PROFILE else MemoryCategory.COMPREHENSIVE

    /** 新建空文件：当前页签决定栏（tab0 = 用户画像，tab1 = 综合记忆）。 */
    fun createFile(name: String) {
        val clean = name.trim().replace(Regex("""[\\/:*?"<>|]"""), "")
        if (clean.isEmpty()) {
            _message.value = "文件名不能为空"
            return
        }
        val category = tabCategory
        viewModelScope.launch {
            when (memoryRepo.getFile(MemoryScope.global(), category, clean)) {
                null -> {
                    val content = "---\nname: $clean\ndescription: \naliases: []\n---\n"
                    when (memoryRepo.writeFile(MemoryScope.global(), category, clean, content, "new")) {
                        is MemoryWriteResult.Success -> Unit
                        is MemoryWriteResult.Conflict -> _message.value = "已存在同名文件：$clean"
                        is MemoryWriteResult.Rejected -> _message.value = "写入被拒绝：$clean"
                    }
                }
                else -> _message.value = "已存在同名文件：$clean"
            }
        }
    }

    /** 导出全局记忆 zip（SAF 目标 [uri]；条目 = 栏目录/文件名.md，栏结构保留）。 */
    fun exportTo(uri: Uri, resolver: ContentResolver) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val all = memoryRepo.getFiles(MemoryScope.global())
                    resolver.openOutputStream(uri)?.use { out ->
                        ZipOutputStream(out).use { zip ->
                            all.forEach { file ->
                                val dir = if (file.category == MemoryCategory.PROFILE) "profile" else "comprehensive"
                                zip.putNextEntry(ZipEntry("$dir/${file.name}.md"))
                                zip.write(file.content.toByteArray())
                                zip.closeEntry()
                            }
                        }
                    } ?: error("无法打开导出目标")
                    all.size
                }
            }
            _message.value = result.fold(
                onSuccess = { "已导出 $it 个记忆文件" },
                onFailure = { "导出失败：${it.message}" },
            )
        }
    }

    fun consumeMessage() {
        _message.value = null
    }
}

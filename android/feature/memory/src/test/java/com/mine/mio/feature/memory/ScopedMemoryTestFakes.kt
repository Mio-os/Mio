package com.mine.mio.feature.memory

import com.mine.mio.core.domain.repository.MemoryRepository
import com.mine.mio.core.model.MemoryCategory
import com.mine.mio.core.model.MemoryFile
import com.mine.mio.core.model.MemoryScope
import com.mine.mio.core.model.MemoryWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

// [ScopedMemoryViewModel] 测试假件（自测试文件拆出守 300 行硬门）：记忆仓库 + 会话仓两 fake，
// 只实现 VM 契约触达的口（记录调用域），其余口 TODO/error。

internal data class MemoryWriteCall(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val content: String,
    val ifVersion: String?,
)

internal data class MemoryDeleteCall(
    val scope: MemoryScope,
    val category: MemoryCategory,
    val name: String,
    val ifVersion: String?,
)

internal class FakeMemoryRepository : MemoryRepository {
    val filesFlowScopes = mutableListOf<MemoryScope>()
    private val fileStates = mutableMapOf<MemoryScope, MutableStateFlow<List<MemoryFile>>>()
    val getFileCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, String>>()
    var getFileResult: MemoryFile? = null
    val writeFileCalls = mutableListOf<MemoryWriteCall>()
    var writeFileResult: MemoryWriteResult = MemoryWriteResult.Success(null)
    var getFileError: Throwable? = null
    var writeFileError: Throwable? = null
    var filesFlowError: Throwable? = null
    override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> {
        filesFlowScopes += scope
        filesFlowError?.let { err -> return flow { throw err } }
        return fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }
    }
    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? {
        getFileCalls += Triple(scope, category, name)
        getFileError?.let { throw it }
        return getFileResult
    }
    override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult {
        writeFileCalls += MemoryWriteCall(scope, category, name, content, ifVersion)
        writeFileError?.let { throw it }
        if (writeFileResult is MemoryWriteResult.Success) {
            fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }.value +=
                MemoryFile(category = category, name = name, content = content, updatedAt = 0L)
        }
        return writeFileResult
    }
    override suspend fun replaceInFile(scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?): MemoryWriteResult = TODO()
    override suspend fun appendToFile(scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?): MemoryWriteResult = TODO()
    val deleteFileCalls = mutableListOf<MemoryDeleteCall>()
    var deleteFileResult: MemoryWriteResult = MemoryWriteResult.Success(null)
    var deleteFileError: Throwable? = null
    override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult {
        deleteFileCalls += MemoryDeleteCall(scope, category, name, ifVersion)
        deleteFileError?.let { throw it }
        return deleteFileResult
    }
    override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult = TODO()
    override suspend fun deleteScopeFiles(scope: MemoryScope): Unit = TODO()
    override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) = Unit
    val reorderCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, List<String>>>()
    var reorderGate: CompletableDeferred<Unit>? = null
    var reorderError: Throwable? = null
    override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) {
        reorderGate?.await()
        reorderCalls += Triple(scope, category, orderedNames)
        reorderError?.let { throw it }
    }
    fun emitFiles(scope: MemoryScope, files: List<MemoryFile>) {
        fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }.value = files
    }
}

// 沉淀调度器假件：只实现状态流与手动沉淀两口（记录调用域），与 VM 契约无关的口 TODO。

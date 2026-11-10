package com.mine.minechat.feature.memory

import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationStatus
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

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
    override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> {
        filesFlowScopes += scope
        return fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }
    }
    override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
    override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? {
        getFileCalls += Triple(scope, category, name)
        return getFileResult
    }
    override suspend fun writeFile(scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?): MemoryWriteResult {
        writeFileCalls += MemoryWriteCall(scope, category, name, content, ifVersion)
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
    override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult {
        deleteFileCalls += MemoryDeleteCall(scope, category, name, ifVersion)
        return deleteFileResult
    }
    override suspend fun updateFileFields(scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String, aliases: List<String>, body: String): MemoryWriteResult = TODO()
    override suspend fun deleteScopeFiles(scope: MemoryScope): Unit = TODO()
    override suspend fun setPinned(scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean) = Unit
    val reorderCalls = mutableListOf<Triple<MemoryScope, MemoryCategory, List<String>>>()
    override suspend fun reorder(scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>) {
        reorderCalls += Triple(scope, category, orderedNames)
    }
    override suspend fun deleteSessionMemory(sessionId: String): Unit = TODO()
    override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>): Unit = TODO()
    override fun runsFlow(scope: MemoryScope): Flow<List<com.mine.minechat.core.model.MemoryConsolidationRun>> = TODO()
    override suspend fun clearRuns(scope: MemoryScope): Unit = TODO()
    fun emitFiles(scope: MemoryScope, files: List<MemoryFile>) {
        fileStates.getOrPut(scope) { MutableStateFlow(emptyList()) }.value = files
    }
}

// 沉淀调度器假件：只实现状态流与手动沉淀两口（记录调用域），与 VM 契约无关的口 TODO。
internal class FakeScheduler : MemoryConsolidationScheduler {
    val statusFlowScopes = mutableListOf<MemoryScope>()
    val organizeScopes = mutableListOf<MemoryScope>()
    override suspend fun pendingTurns(sessionId: String): Int = 0
    override suspend fun consolidateSession(sessionId: String) = TODO()
    override suspend fun consolidateAssistant(assistantId: String) = TODO()
    override suspend fun consolidateGlobal(fullReview: Boolean, taskModelId: String) = TODO()
    override suspend fun organize(scope: MemoryScope) { organizeScopes += scope }
    override suspend fun sweepDerived(cutoff: Long) = Unit
    override fun statusFlow(scope: MemoryScope): Flow<MemoryConsolidationStatus> {
        statusFlowScopes += scope
        return MutableStateFlow(MemoryConsolidationStatus())
    }
}

// 会话仓假件：只实现沉淀会话列表两查询口（记录调用域）；其余口与 VM 契约无关。
internal class FakeSessionRepo : SessionRepository {
    val memoryByParent = mutableListOf<String?>()
    val memoryByAssistant = mutableListOf<String>()
    private val sessionsOfParent = MutableStateFlow<List<ChatSession>>(emptyList())
    override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> {
        memoryByParent += parentSessionId
        return sessionsOfParent
    }
    override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> {
        memoryByAssistant += assistantId
        return sessionsOfParent
    }
    fun emit(sessions: List<ChatSession>) { sessionsOfParent.value = sessions }
    override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = flowOf(emptyList())
    override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = flowOf(emptyList())
    override fun observeMainSessions(): Flow<List<ChatSession>> = flowOf(emptyList())
    override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = emptyList()
    override suspend fun mainSessionIds(): List<String> = emptyList()
    override suspend fun getById(id: String): ChatSession? = null
    override fun observeById(id: String): Flow<ChatSession?> = flowOf(null)
    override suspend fun latestWithMessages(assistantId: String): ChatSession? = null
    override suspend fun upsert(session: ChatSession) = Unit
    override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) = Unit
    override suspend fun delete(id: String) = Unit
    override suspend fun delete(ids: List<String>) = Unit
    override suspend fun setPinned(id: String, pinned: Boolean) = Unit
    override suspend fun setPinned(ids: List<String>, pinned: Boolean) = Unit
    override suspend fun rename(id: String, title: String) = Unit
    override suspend fun touch(id: String) = Unit
    override suspend fun sweepOrphanChildren() = Unit
    override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
    override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) = Unit
}

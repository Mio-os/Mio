package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.ModelDao
import com.mine.mio.core.database.dao.ProviderDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.db.UsageLedgerDao
import com.mine.mio.core.domain.coroutines.runSuspendCatching
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.time.Instant
import java.time.ZoneId

// 持久化用量账本增量记账器（Android 本机与 Linux 服务端共用）：
// 来多少加多少、永不减账；模型维度主键严格取请求用模型 ID（wireId），非显示名、非随机主键 UUID。
class UsageLedgerRecorder(
    private val usageDao: UsageLedgerDao,
    private val sessionDao: SessionDao,
    private val assistantDao: AssistantDao,
    private val modelDao: ModelDao,
    private val providerDao: ProviderDao,
) {
    private val _changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val changes: SharedFlow<Unit> = _changes.asSharedFlow()

    suspend fun recordUserMessage(sessionId: String, createdAt: Long) {
        runSuspendCatching {
            val ts = createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val day = epochToLocalDay(ts)
            val session = sessionDao.getById(sessionId)
            val assistantId = session?.assistantId.orEmpty()
            val assistantName = if (assistantId.isNotBlank()) assistantDao.getById(assistantId)?.name.orEmpty() else ""
            usageDao.recordDelta(
                day = day,
                assistantId = assistantId,
                modelWireId = "",
                assistantNameSnapshot = assistantName,
                userMessages = 1L,
            )
            usageDao.touchActivity(now = ts, day = day)
            _changes.tryEmit(Unit)
        }.onFailure { MineLog.w("UsageLedger", "记录用户消息用量失败", it) }
    }

    suspend fun recordAssistantReply(
        sessionId: String,
        modelId: String?,
        usage: TokenUsage?,
        stats: GenerationStats?,
        createdAt: Long,
    ) {
        runSuspendCatching {
            val ts = createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val day = epochToLocalDay(ts)
            val session = sessionDao.getById(sessionId)
            val assistantId = session?.assistantId.orEmpty()
            val assistantName = if (assistantId.isNotBlank()) assistantDao.getById(assistantId)?.name.orEmpty() else ""
            val resolvedModel = resolveModelKey(modelId)
            val reqCount = stats?.requestCount?.toLong()?.takeIf { it > 0L }
                ?: if (usage != null && (usage.promptTokens > 0 || usage.completionTokens > 0)) 1L else 0L
            usageDao.recordDelta(
                day = day,
                assistantId = assistantId,
                modelWireId = resolvedModel.wireId,
                assistantNameSnapshot = assistantName,
                providerType = resolvedModel.providerType,
                promptTokens = (usage?.promptTokens ?: 0).toLong().coerceAtLeast(0L),
                completionTokens = (usage?.completionTokens ?: 0).toLong().coerceAtLeast(0L),
                cachedTokens = (usage?.cachedTokens ?: 0).toLong().coerceAtLeast(0L),
                assistantMessages = 1L,
                requestCount = reqCount,
                modelTimeMs = (stats?.modelTimeMs ?: 0L).coerceAtLeast(0L),
                toolTimeMs = (stats?.toolTimeMs ?: 0L).coerceAtLeast(0L),
                ttftSumMs = (stats?.ttftSumMs ?: 0L).coerceAtLeast(0L),
                ttftCount = (stats?.ttftCount ?: 0).toLong().coerceAtLeast(0L),
            )
            usageDao.touchActivity(now = ts, day = day)
            _changes.tryEmit(Unit)
        }.onFailure { MineLog.w("UsageLedger", "记录回复用量失败", it) }
    }

    suspend fun recordSessionCreated(createdAt: Long) {
        runSuspendCatching {
            val ts = createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val day = epochToLocalDay(ts)
            usageDao.touchActivity(now = ts, day = day, sessionIncrement = 1L)
            _changes.tryEmit(Unit)
        }.onFailure { MineLog.w("UsageLedger", "记录新建会话失败", it) }
    }

    internal fun notifyChanged() {
        _changes.tryEmit(Unit)
    }

    private suspend fun resolveModelKey(rawModelId: String?): ResolvedModelKey {
        val raw = rawModelId?.trim().orEmpty()
        if (raw.isEmpty()) return ResolvedModelKey("", "")
        val entity = modelDao.getById(raw)
        if (entity != null) {
            val wire = entity.wireId.trim().ifEmpty { raw }
            val providerType = providerDao.getById(entity.providerId)?.type.orEmpty()
            return ResolvedModelKey(wireId = wire, providerType = providerType)
        }
        return ResolvedModelKey(wireId = raw, providerType = "")
    }
}

private data class ResolvedModelKey(
    val wireId: String,
    val providerType: String,
)

internal fun epochToLocalDay(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

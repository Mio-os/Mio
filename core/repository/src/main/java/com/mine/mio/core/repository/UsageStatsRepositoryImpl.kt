package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.AssistantDao
import com.mine.mio.core.database.dao.MessageDao
import com.mine.mio.core.database.dao.ModelDao
import com.mine.mio.core.database.dao.ProviderDao
import com.mine.mio.core.database.dao.SessionDao
import com.mine.mio.core.database.db.AssistantUsageRow
import com.mine.mio.core.database.db.ModelUsageRow
import com.mine.mio.core.database.db.UsageLedgerDao
import com.mine.mio.core.database.db.UsageMetricsRow
import com.mine.mio.core.database.db.UsageNodeMetaEntity
import com.mine.mio.core.domain.repository.UsageStatsRepository
import com.mine.mio.core.model.AssistantUsageSummary
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.DailyUsagePoint
import com.mine.mio.core.model.ModelUsageSummary
import com.mine.mio.core.model.UsageMetrics
import com.mine.mio.core.model.UsageNodeProfile
import com.mine.mio.core.model.UsageStats
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId

// 持久化账本用量统计仓库实现：
// 1. 首次读取执行一次幂等存量回填（从 message/session 导入旧记录后置 backfilled=true，永不重复）；
// 2. 全部统计从独立 usage.db 读取，删除会话/助手/模型绝不掉数；
// 3. 模型维度恒按 wireId（请求用模型 ID）聚合，在线模型补充显示名与品牌图标元数据。
class UsageStatsRepositoryImpl(
    private val usageDao: UsageLedgerDao,
    private val messageDao: MessageDao,
    private val sessionDao: SessionDao,
    private val assistantDao: AssistantDao,
    private val modelDao: ModelDao,
    private val providerDao: ProviderDao,
    private val recorder: UsageLedgerRecorder,
) : UsageStatsRepository {

    private val backfillLock = Mutex()

    override suspend fun load(): UsageStats {
        ensureBackfilled()
        val zone = ZoneId.systemDefault()
        val todayDate = LocalDate.now(zone)
        val todayKey = todayDate.toString()
        val day7Key = todayDate.minusDays(6).toString()
        val day30Key = todayDate.minusDays(29).toString()

        val today = usageDao.aggregateSince(todayKey).toModel()
        val last7 = usageDao.aggregateSince(day7Key).toModel()
        val last30 = usageDao.aggregateSince(day30Key).toModel()
        val total = usageDao.aggregateSince("").toModel()

        val rawSeries = usageDao.dailySeriesSince(day30Key).associateBy { it.day }
        val dailySeries = (29 downTo 0).map { offset ->
            val d = todayDate.minusDays(offset.toLong()).toString()
            val row = rawSeries[d]
            DailyUsagePoint(
                day = d,
                promptTokens = row?.promptTokens ?: 0L,
                completionTokens = row?.completionTokens ?: 0L,
                cachedTokens = row?.cachedTokens ?: 0L,
                userMessages = row?.userMessages ?: 0L,
                assistantMessages = row?.assistantMessages ?: 0L,
                requestCount = row?.requestCount ?: 0L,
            )
        }

        val assistants = assistantDao.getAll()
        val assistantMap = assistants.associateBy { it.id }
        val sessionCountsByAssistant = sessionDao.countMainByAssistant().associate { it.assistantId to it.count }
        val providers = providerDao.getAll()
        val providerMap = providers.associateBy { it.id }
        val models = modelDao.observeAll().first()
        val modelsByWire = models.groupBy { it.wireId.trim().ifEmpty { it.id } }

        fun mapAssistants(rows: List<AssistantUsageRow>): List<AssistantUsageSummary> = rows.map { row ->
            val live = assistantMap[row.assistantId]
            AssistantUsageSummary(
                assistantId = row.assistantId,
                name = live?.name?.takeIf { it.isNotBlank() }
                    ?: row.nameSnapshot.takeIf { it.isNotBlank() }
                    ?: row.assistantId.take(8),
                avatar = live?.avatar.orEmpty(),
                promptTokens = row.promptTokens,
                completionTokens = row.completionTokens,
                cachedTokens = row.cachedTokens,
                userMessages = row.userMessages,
                assistantMessages = row.assistantMessages,
                requestCount = row.requestCount,
                sessionCount = sessionCountsByAssistant[row.assistantId] ?: 0L,
            )
        }

        fun mapModels(rows: List<ModelUsageRow>): List<ModelUsageSummary> = rows.map { row ->
            val live = modelsByWire[row.modelWireId]?.firstOrNull()
            val liveProviderType = live?.let { providerMap[it.providerId]?.type }.orEmpty()
            ModelUsageSummary(
                modelWireId = row.modelWireId,
                displayName = live?.displayName.orEmpty(),
                providerType = liveProviderType.ifBlank { row.providerType },
                promptTokens = row.promptTokens,
                completionTokens = row.completionTokens,
                cachedTokens = row.cachedTokens,
                assistantMessages = row.assistantMessages,
                requestCount = row.requestCount,
                modelTimeMs = row.modelTimeMs,
            )
        }

        val meta = usageDao.getMeta() ?: UsageNodeMetaEntity()
        val mainSessions = sessionDao.countMainSessions()
        val derivedSessions = sessionDao.countDerivedSessions()
        val distinctDays = usageDao.distinctActiveDays()
        val activeDays = maxOf(meta.activeDays, distinctDays)

        return UsageStats(
            todayTokens = today.totalTokens,
            totalTokens = total.totalTokens,
            todayMessages = today.userMessages,
            totalMessages = total.userMessages,
            today = today,
            last7Days = last7,
            last30Days = last30,
            total = total,
            dailySeries = dailySeries,
            byAssistant = mapAssistants(usageDao.byAssistantSince("")),
            byModel = mapModels(usageDao.byModelSince("")),
            byAssistantToday = mapAssistants(usageDao.byAssistantSince(todayKey)),
            byModelToday = mapModels(usageDao.byModelSince(todayKey)),
            byAssistant7d = mapAssistants(usageDao.byAssistantSince(day7Key)),
            byModel7d = mapModels(usageDao.byModelSince(day7Key)),
            byAssistant30d = mapAssistants(usageDao.byAssistantSince(day30Key)),
            byModel30d = mapModels(usageDao.byModelSince(day30Key)),
            nodeProfile = UsageNodeProfile(
                firstUsedAt = meta.firstUsedAt,
                activeDays = activeDays,
                totalSessionsCreated = maxOf(meta.totalSessionsCreated, (mainSessions + derivedSessions).toLong()),
                currentMainSessions = mainSessions,
                currentSubagentSessions = derivedSessions,
                assistantCount = assistants.size,
                modelCount = models.size,
                providerCount = providers.size,
            ),
        )
    }

    override fun observe(): Flow<UsageStats> = flow {
        emit(load())
        recorder.changes.collect {
            emit(load())
        }
    }

    // 幂等一次性存量回填：老库升级至 usage.db 时把当前已有 message/session 记入账本一次。
    private suspend fun ensureBackfilled() {
        val current = usageDao.getMeta()
        if (current?.backfilled == true) return
        backfillLock.withLock {
            val rechecked = usageDao.getMeta()
            if (rechecked?.backfilled == true) return@withLock

            val rows = messageDao.loadUsageBackfillRows()
            var earliest = rechecked?.firstUsedAt?.takeIf { it > 0L } ?: Long.MAX_VALUE
            val userRole = ChatRole.User.name
            val assistantRole = ChatRole.Assistant.name

            for (row in rows) {
                val ts = row.createdAt.takeIf { it > 0L } ?: continue
                if (ts < earliest) earliest = ts
                val day = epochToLocalDay(ts)
                when (row.role) {
                    userRole -> if (row.isSelected) {
                        usageDao.recordDelta(
                            day = day,
                            assistantId = row.assistantId,
                            modelWireId = "",
                            assistantNameSnapshot = row.assistantName,
                            userMessages = 1L,
                        )
                    }
                    assistantRole -> {
                        val hasUsage = row.promptTokens > 0L || row.completionTokens > 0L || row.cachedTokens > 0L || row.requestCount > 0L
                        val reqCount = if (row.requestCount > 0L) row.requestCount else if (hasUsage) 1L else 0L
                        if (hasUsage || row.modelWireId.isNotBlank()) {
                            usageDao.recordDelta(
                                day = day,
                                assistantId = row.assistantId,
                                modelWireId = row.modelWireId,
                                assistantNameSnapshot = row.assistantName,
                                providerType = row.providerType,
                                promptTokens = row.promptTokens.coerceAtLeast(0L),
                                completionTokens = row.completionTokens.coerceAtLeast(0L),
                                cachedTokens = row.cachedTokens.coerceAtLeast(0L),
                                assistantMessages = 1L,
                                requestCount = reqCount,
                                modelTimeMs = row.modelTimeMs.coerceAtLeast(0L),
                                toolTimeMs = row.toolTimeMs.coerceAtLeast(0L),
                                ttftSumMs = row.ttftSumMs.coerceAtLeast(0L),
                                ttftCount = row.ttftCount.coerceAtLeast(0L),
                            )
                        }
                    }
                }
            }

            val earliestSession = sessionDao.earliestCreatedAt()
            if (earliestSession != null && earliestSession > 0L && earliestSession < earliest) {
                earliest = earliestSession
            }
            val totalSessions = (sessionDao.countMainSessions() + sessionDao.countDerivedSessions()).toLong()
            val distinctDays = usageDao.distinctActiveDays()
            val latestDay = usageDao.latestActiveDay().orEmpty()
            val base = rechecked ?: UsageNodeMetaEntity()
            usageDao.upsertMeta(
                base.copy(
                    firstUsedAt = if (earliest == Long.MAX_VALUE) base.firstUsedAt else earliest,
                    activeDays = maxOf(base.activeDays, distinctDays),
                    lastActiveDay = maxOf(base.lastActiveDay, latestDay),
                    totalSessionsCreated = maxOf(base.totalSessionsCreated, totalSessions),
                    backfilled = true,
                ),
            )
        }
    }
}

private fun UsageMetricsRow.toModel() = UsageMetrics(
    promptTokens = promptTokens,
    completionTokens = completionTokens,
    cachedTokens = cachedTokens,
    userMessages = userMessages,
    assistantMessages = assistantMessages,
    requestCount = requestCount,
    modelTimeMs = modelTimeMs,
    toolTimeMs = toolTimeMs,
    ttftSumMs = ttftSumMs,
    ttftCount = ttftCount,
)

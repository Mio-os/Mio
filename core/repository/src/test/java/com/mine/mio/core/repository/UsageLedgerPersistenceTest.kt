package com.mine.mio.core.repository

import com.mine.mio.core.database.di.inMemoryMioDatabase
import com.mine.mio.core.database.di.inMemoryUsageDatabase
import com.mine.mio.core.database.entity.AssistantEntity
import com.mine.mio.core.database.entity.ModelEntity
import com.mine.mio.core.database.entity.ProviderEntity
import com.mine.mio.core.database.entity.SessionEntity
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.TokenUsage
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 持久化用量账本核心契约回归：
// 1. 增量只增不减：删会话/删助手/删模型后历史 Token、消息与分布排行完整保留；
// 2. 模型维度严格按请求用模型 ID（wireId）归并，不同显示名/跨提供商同名自动合并；
// 3. 首次读取一次性存量回填幂等，不重复翻倍。
class UsageLedgerPersistenceTest {

    @Test
    fun `ledger merges by model wireId and survives deleting session, assistant, and model`() = runBlocking {
        val mioDb = inMemoryMioDatabase()
        val usageDb = inMemoryUsageDatabase()
        try {
            val providerDao = mioDb.providerDao()
            val modelDao = mioDb.modelDao()
            val assistantDao = mioDb.assistantDao()
            val sessionDao = mioDb.sessionDao()
            val messageDao = mioDb.messageDao()
            val partDao = mioDb.messagePartDao()
            val usageDao = usageDb.usageLedgerDao()

            providerDao.upsert(ProviderEntity(id = "p1", name = "Google 官方", type = "Google", apiKey = "", baseUrl = ""))
            providerDao.upsert(ProviderEntity(id = "p2", name = "中转站", type = "OpenAI", apiKey = "", baseUrl = ""))
            // 两个不同 UUID、不同显示名，但请求用模型 ID（wire_id）相同的模型
            modelDao.upsert(ModelEntity(id = "uuid-m1", wireId = "gemini-2.5-pro", displayName = "我的 Pro", providerId = "p1"))
            modelDao.upsert(ModelEntity(id = "uuid-m2", wireId = "gemini-2.5-pro", displayName = "中转 Gemini", providerId = "p2"))
            modelDao.upsert(ModelEntity(id = "uuid-m3", wireId = "claude-sonnet-4", displayName = "编程主力", providerId = "p2"))

            assistantDao.upsert(AssistantEntity(id = "a1", name = "代码助手", avatar = ""))
            assistantDao.upsert(AssistantEntity(id = "a2", name = "日常助手", avatar = ""))
            sessionDao.upsert(SessionEntity(id = "s1", assistantId = "a1", title = "测试会话 1", createdAt = System.currentTimeMillis()))
            sessionDao.upsert(SessionEntity(id = "s2", assistantId = "a2", title = "测试会话 2", createdAt = System.currentTimeMillis()))

            val recorder = UsageLedgerRecorder(usageDao, sessionDao, assistantDao, modelDao, providerDao)
            val statsRepo = UsageStatsRepositoryImpl(usageDao, messageDao, sessionDao, assistantDao, modelDao, providerDao, recorder)
            val messageRepo = MessageRepositoryImpl(
                messageDao = messageDao,
                messagePartDao = partDao,
                attachments = StubAttachmentRepository(),
                sweepSubagentOrphans = {},
                tx = RoomTransactionRunner(mioDb),
                usageRecorder = recorder,
            )

            // 先完成建账（此时已回填上述 2 个预置会话），再验证新增会话累加不因删除归零
            statsRepo.load()
            recorder.recordSessionCreated(System.currentTimeMillis())

            val now = System.currentTimeMillis()
            messageRepo.appendUser("s1", "u1", listOf(ChatMessagePart.Text("你好")), parentId = null)
            messageRepo.appendAssistant(
                sessionId = "s1",
                id = "r1",
                parentId = "u1",
                parts = listOf(ChatMessagePart.Text("你好！")),
                modelId = "uuid-m1",
                usage = TokenUsage(promptTokens = 1000, cachedTokens = 400, completionTokens = 300),
                lastUsage = null,
                stats = GenerationStats(requestCount = 1, modelTimeMs = 3000, toolTimeMs = 500, ttftSumMs = 800, ttftCount = 1),
                createdAt = now,
                finishedAt = now + 3000,
            )
            messageRepo.appendUser("s2", "u2", listOf(ChatMessagePart.Text("再来一次")), parentId = null)
            messageRepo.appendAssistant(
                sessionId = "s2",
                id = "r2",
                parentId = "u2",
                parts = listOf(ChatMessagePart.Text("好的")),
                modelId = "uuid-m2",
                usage = TokenUsage(promptTokens = 2000, cachedTokens = 600, completionTokens = 500),
                lastUsage = null,
                stats = GenerationStats(requestCount = 2, modelTimeMs = 5000, toolTimeMs = 0, ttftSumMs = 1200, ttftCount = 2),
                createdAt = now,
                finishedAt = now + 5000,
            )
            messageRepo.appendAssistant(
                sessionId = "s1",
                id = "r3",
                parentId = "u1",
                parts = listOf(ChatMessagePart.Text("Claude 回复")),
                modelId = "uuid-m3",
                usage = TokenUsage(promptTokens = 500, cachedTokens = 0, completionTokens = 200),
                lastUsage = null,
                stats = GenerationStats(requestCount = 1, modelTimeMs = 2000),
                createdAt = now,
                finishedAt = now + 2000,
            )

            // 全部删掉会话、助手与模型，模拟用户清空聊天记录与配置
            sessionDao.deleteById("s1")
            sessionDao.deleteById("s2")
            modelDao.deleteById("uuid-m1")
            modelDao.deleteById("uuid-m2")
            modelDao.deleteById("uuid-m3")
            assistantDao.delete(AssistantEntity(id = "a1", name = "代码助手", avatar = ""))
            assistantDao.delete(AssistantEntity(id = "a2", name = "日常助手", avatar = ""))

            val stats = statsRepo.load()
            assertEquals(4500L, stats.totalTokens)
            assertEquals(4500L, stats.todayTokens)
            assertEquals(3500L, stats.total.promptTokens)
            assertEquals(1000L, stats.total.completionTokens)
            assertEquals(1000L, stats.total.cachedTokens)
            assertEquals(2L, stats.total.userMessages)
            assertEquals(3L, stats.total.assistantMessages)
            assertEquals(4L, stats.total.requestCount)
            assertEquals(3L, stats.nodeProfile.totalSessionsCreated)
            assertEquals(30, stats.dailySeries.size)

            // 两个不同 UUID / 不同显示名的 gemini-2.5-pro 合并到同一模型 ID 下
            assertEquals(2, stats.byModel.size)
            val gemini = stats.byModel.first { it.modelWireId == "gemini-2.5-pro" }
            assertEquals(3800L, gemini.totalTokens)
            assertEquals(3L, gemini.requestCount)
            val claude = stats.byModel.first { it.modelWireId == "claude-sonnet-4" }
            assertEquals(700L, claude.totalTokens)

            // 助手虽已删，仍保留快照名与用量排行
            assertEquals(2, stats.byAssistant.size)
            val a1 = stats.byAssistant.first { it.assistantId == "a1" }
            assertEquals("代码助手", a1.name)
            assertEquals(2000L, a1.totalTokens)
            val a2 = stats.byAssistant.first { it.assistantId == "a2" }
            assertEquals("日常助手", a2.name)
            assertEquals(2500L, a2.totalTokens)
        } finally {
            mioDb.close()
            usageDb.close()
        }
    }

    @Test
    fun `legacy messages backfill into usage ledger exactly once`() = runBlocking {
        val mioDb = inMemoryMioDatabase()
        val usageDb = inMemoryUsageDatabase()
        try {
            val now = System.currentTimeMillis()
            mioDb.providerDao().upsert(ProviderEntity(id = "p1", name = "OpenAI", type = "OpenAI", apiKey = "", baseUrl = ""))
            mioDb.modelDao().upsert(ModelEntity(id = "m-uuid", wireId = "gpt-4o", displayName = "自定义名", providerId = "p1"))
            mioDb.assistantDao().upsert(AssistantEntity(id = "a1", name = "老助手", avatar = ""))
            mioDb.sessionDao().upsert(SessionEntity(id = "s1", assistantId = "a1", title = "老会话", createdAt = now))
            mioDb.messageDao().upsert(
                com.mine.mio.core.database.entity.MessageEntity(
                    id = "m-reply",
                    sessionId = "s1",
                    role = "Assistant",
                    parentId = null,
                    swipeGroupId = "m-reply",
                    content = "hi",
                    modelId = "m-uuid",
                    createdAt = now,
                    promptTokens = 800,
                    completionTokens = 200,
                    cachedTokens = 100,
                    statsRequestCount = 1,
                ),
            )

            val recorder = UsageLedgerRecorder(
                usageDb.usageLedgerDao(),
                mioDb.sessionDao(),
                mioDb.assistantDao(),
                mioDb.modelDao(),
                mioDb.providerDao(),
            )
            val statsRepo = UsageStatsRepositoryImpl(
                usageDb.usageLedgerDao(),
                mioDb.messageDao(),
                mioDb.sessionDao(),
                mioDb.assistantDao(),
                mioDb.modelDao(),
                mioDb.providerDao(),
                recorder,
            )

            val first = statsRepo.load()
            val second = statsRepo.load()
            assertEquals(1000L, first.totalTokens)
            assertEquals(1000L, second.totalTokens)
            assertTrue(first.byModel.any { it.modelWireId == "gpt-4o" && it.totalTokens == 1000L })
            assertTrue(first.byAssistant.any { it.assistantId == "a1" && it.name == "老助手" && it.totalTokens == 1000L })
        } finally {
            mioDb.close()
            usageDb.close()
        }
    }
}

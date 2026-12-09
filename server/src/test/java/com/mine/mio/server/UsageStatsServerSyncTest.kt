package com.mine.mio.server

import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.GenerationStats
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.TokenUsage
import com.mine.mio.core.model.UsageStats
import com.mine.mio.core.server.api.ServerProtocol
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.io.TempDir

// 无头服务端持久账本端到端回归：
// 写消息落库 → 删会话 → 经 /api/v1/stats/usage 拉取统计（按助手 + 按模型 wireId）→ 冷重启服务端后账本仍完好。
class UsageStatsServerSyncTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    @Test
    fun `headless server persists usage ledger across session delete and restart`(@TempDir tempDir: File) = runBlocking {
        val token = "usage-e2e-token"
        val options = ServerLaunchOptions(
            dataDir = tempDir,
            host = "127.0.0.1",
            port = 0,
            explicitToken = token,
            explicitName = "LinuxUsageNode",
        )

        HeadlessMioServer.start(options).use { server ->
            val providers = server.koin.get<ProviderRepository>()
            val models = server.koin.get<ModelRepository>()
            val assistants = server.koin.get<AssistantRepository>()
            val sessions = server.koin.get<SessionRepository>()
            val messages = server.koin.get<MessageRepository>()

            providers.upsert(Provider(id = "p1", name = "Google", type = ProviderType.Google, baseUrl = "https://example.com", apiKey = ""))
            models.upsert(ModelInfo(id = "uuid-model-1", wireId = "gemini-2.5-pro", name = "我的显示名", providerId = "p1", type = ModelType.CHAT))
            assistants.upsert(Assistant(id = "asst-1", name = "云端助手", avatar = ""))
            sessions.upsert(ChatSession(id = "sess-1", assistantId = "asst-1", title = "会话1"))

            val now = System.currentTimeMillis()
            messages.appendUser("sess-1", "u1", listOf(ChatMessagePart.Text("hi")))
            messages.appendAssistant(
                sessionId = "sess-1",
                id = "r1",
                parts = listOf(ChatMessagePart.Text("hello")),
                modelId = "uuid-model-1",
                usage = TokenUsage(promptTokens = 1200, cachedTokens = 300, completionTokens = 400),
                lastUsage = null,
                stats = GenerationStats(requestCount = 1, modelTimeMs = 2000, ttftSumMs = 500, ttftCount = 1),
                createdAt = now,
                finishedAt = now + 2000,
            )

            // 删除会话后，usage.db 持久化账本应原样留存
            sessions.delete("sess-1")

            val stats = fetchUsage(server.actualPort(), token)
            assertEquals(1600L, stats.totalTokens)
            assertEquals(1L, stats.total.userMessages)
            assertEquals(1L, stats.total.assistantMessages)
            assertEquals(1, stats.byModel.size)
            assertEquals("gemini-2.5-pro", stats.byModel.first().modelWireId)
            assertEquals(1600L, stats.byModel.first().totalTokens)
            assertEquals("云端助手", stats.byAssistant.first().name)
        }

        // 冷重启服务端，验证独立 usage.db 磁盘持久化完整
        HeadlessMioServer.start(options).use { server ->
            val stats = fetchUsage(server.actualPort(), token)
            assertEquals(1600L, stats.totalTokens)
            assertTrue(stats.byModel.any { it.modelWireId == "gemini-2.5-pro" && it.totalTokens == 1600L })
            assertTrue(stats.nodeProfile.totalSessionsCreated >= 1L)
            assertTrue(File(tempDir, "databases/usage.db").isFile)
        }
    }

    private fun fetchUsage(port: Int, token: String): UsageStats {
        val req = Request.Builder()
            .url("http://127.0.0.1:$port/api/v1/stats/usage")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        return http.newCall(req).execute().use { resp ->
            assertEquals(200, resp.code)
            ServerProtocol.json.decodeFromString<UsageStats>(resp.body.string())
        }
    }
}

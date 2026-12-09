package com.mine.mio.core.repository

import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.MessageRepository
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.network.di.networkCoreModule
import com.mine.mio.core.repository.di.RepositoryPaths
import com.mine.mio.core.repository.di.repositoryCoreModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.koin.dsl.koinApplication
import java.io.File

// 纯 JVM 无头服务端数据栈冒烟（databaseJvmModule + networkCoreModule + repositoryCoreModule，零 DataStore 依赖）：
// 写入 Provider（含 AES-GCM 密文校验）/ Model / Assistant / Session / Message / Selection / UserProfile，
// 关库重启后验证全链路零丢失落盘。
class HeadlessDataStackSmokeTest {

    @Test
    fun fullDataStackPersistsAcrossColdRestartOnPureJvm(@TempDir root: File) = runBlocking {
        val dbDir = File(root, "databases")
        val filesDir = File(root, "files")
        val cacheDir = File(root, "cache")
        val noBackupDir = File(root, "no-backup")

        fun boot() = koinApplication {
            modules(
                databaseJvmModule(dbDir),
                networkCoreModule { cacheDir },
                repositoryCoreModule(paths = { RepositoryPaths(filesDir, cacheDir, noBackupDir) }),
            )
        }

        val secretKey = "sk-mio-headless-test-secret-0123456789"
        val app1 = boot()
        try {
            val koin = app1.koin
            val providers = koin.get<ProviderRepository>()
            val models = koin.get<ModelRepository>()
            val assistants = koin.get<AssistantRepository>()
            val sessions = koin.get<SessionRepository>()
            val messages = koin.get<MessageRepository>()
            val selection = koin.get<SelectionStore>()
            val userProfile = koin.get<UserProfileRepository>()

            providers.upsert(Provider(id = "p1", name = "OpenAI", type = ProviderType.OpenAI, apiKey = secretKey))
            val rawStoredKey = koin.get<MioDatabase>().providerDao().getById("p1")!!.apiKey
            assertTrue(rawStoredKey.startsWith("enc:v1:"), "Expected encrypted API key in DB, got: $rawStoredKey")
            assertNotEquals(secretKey, rawStoredKey)

            models.upsert(ModelInfo(id = "m1", wireId = "gpt-5", name = "GPT-5", providerId = "p1", type = ModelType.CHAT))
            assistants.upsert(Assistant(id = "a1", name = "Mio Headless", avatar = "", description = "Be concise."))
            sessions.upsert(ChatSession(id = "s1", title = "JVM 冒烟会话", assistantId = "a1"))
            messages.appendUser("s1", "msg-u1", listOf(ChatMessagePart.Text("你好 Mio")))
            messages.appendAssistant("s1", "msg-a1", listOf(ChatMessagePart.Text("纯 JVM 数据层已就绪")), "m1")

            selection.setModelId("m1")
            selection.setAssistantId("a1")
            selection.setSessionId("s1")
            userProfile.setProfileName("HeadlessOwner")
        } finally {
            app1.koin.get<MioDatabase>().close()
            app1.koin.get<UsageDatabase>().close()
            app1.koin.get<RuntimeLogDatabase>().close()
            app1.close()
        }

        val app2 = boot()
        try {
            val koin = app2.koin
            val restoredProvider = koin.get<ProviderRepository>().getById("p1")!!
            assertEquals(secretKey, restoredProvider.apiKey)
            assertEquals("gpt-5", koin.get<ModelRepository>().getById("m1")!!.wireId)
            assertEquals("Mio Headless", koin.get<AssistantRepository>().getById("a1")!!.name)

            val savedSessionId = koin.get<SelectionStore>().sessionId.first()
            assertEquals("m1", koin.get<SelectionStore>().modelId.first())
            assertEquals("a1", koin.get<SelectionStore>().assistantId.first())
            assertEquals("s1", savedSessionId)
            assertEquals("HeadlessOwner", koin.get<UserProfileRepository>().userProfile.first().name)

            val timeline = koin.get<MessageRepository>().getTimeline(savedSessionId).messages
            assertEquals(listOf("msg-u1", "msg-a1"), timeline.map { it.id })
            assertEquals(
                listOf("你好 Mio", "纯 JVM 数据层已就绪"),
                timeline.map { (it.parts.single() as ChatMessagePart.Text).content },
            )
        } finally {
            app2.koin.get<MioDatabase>().close()
            app2.koin.get<UsageDatabase>().close()
            app2.koin.get<RuntimeLogDatabase>().close()
            app2.close()
        }
    }
}

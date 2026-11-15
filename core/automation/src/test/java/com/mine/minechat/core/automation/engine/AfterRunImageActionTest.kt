package com.mine.minechat.core.automation.engine

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.domain.repository.ImageGenerationRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.ReplyImageRepository
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.model.AutomationAction
import kotlinx.coroutines.flow.flowOf
import com.mine.minechat.core.model.AutomationRun
import com.mine.minechat.core.model.AutomationRunStatus
import com.mine.minechat.core.model.AutomationTask
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.SessionConfig
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AfterRunImageActionTest {
    private var task = AutomationTask("custom-task", "image", "", anchorType = "GLOBAL", anchorId = "", action = AutomationAction.REPLY_IMAGE)
    private var imageModelId = "session-model"
    private var replyExists = true
    private var fails = false
    private val claimed = mutableSetOf<Pair<String, String>>()
    private val generated = mutableListOf<String>()
    private val attached = mutableListOf<Pair<String, String>>()
    private val histories = mutableListOf<AutomationRun>()

    private val action = AfterRunImageAction(
        tasks = object : AutomationRepository by unused() {
            override val tasks get() = flowOf(listOf(task))
            override suspend fun recordRun(run: AutomationRun) { histories += run }
        },
        sessions = object : SessionRepository by unused() {
            override suspend fun getById(id: String) = ChatSession(
                id, "Chat", assistantId = "a", config = SessionConfig(imageModelId = imageModelId),
            )
        },
        assistants = unused(),
        models = object : ModelRepository by unused() {
            override suspend fun getById(id: String) = ModelInfo(id, "wire-$id", id, "p", type = ModelType.IMAGE)
        },
        providers = object : ProviderRepository by unused() {
            override suspend fun getById(id: String) = Provider(id, id, ProviderType.OpenAI)
        },
        generator = object : ImageGenerationRepository {
            override suspend fun generate(provider: Provider, modelName: String, prompt: String): ByteArray {
                generated += modelName
                assertTrue("original reply" in prompt)
                if (fails) error("provider failed")
                return byteArrayOf(1)
            }
        },
        replies = object : ReplyImageRepository {
            override suspend fun claim(sessionId: String, replyId: String): String? =
                if (replyExists && claimed.add(sessionId to replyId)) "original reply" else null

            override suspend fun attach(sessionId: String, replyId: String, bytes: ByteArray): Boolean {
                attached += sessionId to replyId
                return true
            }
        },
    )

    @Test
    fun `only one image attaches to the original reply and configured rule model takes precedence`() = runBlocking {
        task = task.copy(modelId = "override")
        assertTrue(action.generateOnce("s", "reply"))
        assertFalse(action.generateOnce("s", "reply"))
        assertEquals(listOf("wire-override"), generated)
        assertEquals(listOf("s" to "reply"), attached)
        assertEquals(AutomationRunStatus.COMPLETED, histories.single().status)
        assertEquals("custom-task", histories.single().taskId)
    }

    @Test
    fun `disabled rules or missing replies never call the provider`() = runBlocking {
        task = task.copy(enabled = false)
        assertFalse(action.generateOnce("s", "reply"))
        task = task.copy(enabled = true)
        replyExists = false
        assertFalse(action.generateOnce("s", "reply"))
        assertTrue(generated.isEmpty())
        assertTrue(claimed.isEmpty())
    }

    @Test
    fun `missing model is skipped and provider failure never attaches an image or retries a duplicate`() = runBlocking {
        imageModelId = ""
        assertFalse(action.generateOnce("s", "first"))
        assertTrue(generated.isEmpty())
        imageModelId = "session-model"
        fails = true
        assertFalse(action.generateOnce("s", "second"))
        assertFalse(action.generateOnce("s", "second"))
        assertEquals(listOf("wire-session-model"), generated)
        assertTrue(attached.isEmpty())
        assertEquals(listOf(AutomationRunStatus.SKIPPED, AutomationRunStatus.FAILED), histories.map { it.status })
    }

    private inline fun <reified T : Any> unused(): T = Proxy.newProxyInstance(
        T::class.java.classLoader, arrayOf(T::class.java),
    ) { _, method, _ -> error("Unexpected access to ${method.name}") } as T
}

package com.mine.minechat.feature.tools

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.SessionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantLocalToolsViewModelTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeAssistantRepository : AssistantRepository {
        override val assistants: Flow<List<Assistant>> = MutableStateFlow(emptyList())
        val stored = mutableMapOf<String, Assistant>()
        val upserts = mutableListOf<Assistant>()
        override fun assistantsSnapshot(): List<Assistant> = TODO()
        override suspend fun assistantsNow(): List<Assistant> = TODO()
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upserts += assistant
            stored[assistant.id] = assistant
        }
        override suspend fun delete(id: String) {
            TODO()
        }
        override suspend fun copy(id: String): Assistant? = TODO()
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    @Test
    fun `工具开关加且去重移除不变均即时upsert`() = runTest {
        val repo = FakeAssistantRepository().apply {
            stored["a1"] = Assistant(
                id = "a1", name = "助手", avatar = "", modelId = "m1",
                knowledgeBaseId = "kb", workenvId = "workspace", imageModelId = "image-model",
            )
        }
        val vm = AssistantLocalToolsViewModel(repo)
        vm.load("a1")
        vm.onToggleTool("moegirl", true)
        assertEquals(listOf("moegirl"), vm.assistant.value?.localTools, "开启即入列表")
        vm.onToggleTool("moegirl", true)
        assertEquals(listOf("moegirl"), vm.assistant.value?.localTools, "已开再开 distinct 去重不叠行")
        vm.onToggleTool("moegirl", false)
        assertEquals(emptyList<String>(), vm.assistant.value?.localTools, "关闭即移除")
        vm.onToggleTool("moegirl", false)
        assertEquals(emptyList<String>(), vm.assistant.value?.localTools, "关不存在的工具：列表不变")
        assertTrue(repo.upserts.all {
            it.knowledgeBaseId == "kb" && it.workenvId == "workspace" && it.imageModelId == "image-model"
        })
        assertEquals(4, repo.upserts.size, "每次开关都即时 upsert（照 AssistantEditViewModel 的即时编辑套路）")
    }

    @Test
    fun `load前一切操作no-op零落库`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = AssistantLocalToolsViewModel(repo)
        vm.onToggleTool("moegirl", true)
        assertTrue(repo.upserts.isEmpty(), "助手未载入：null 守卫拦下全部写路径")
        assertNull(vm.assistant.value)
    }
}

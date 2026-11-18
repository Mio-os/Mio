package com.mine.minechat.feature.provider

import com.mine.minechat.core.domain.task.pickTestModel

import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

// 连接测试的模型选择契约（2026-11-14 用户报：多模型提供商只能测字母序第一个）。
// 挑选器传 id ⇒ 用它；id 无效（非 CHAT / 已删 / 空）⇒ 回落第一个 CHAT，绝不因此不打网络。
@OptIn(ExperimentalCoroutinesApi::class)
class ProviderTestModelPickTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun vmWith(models: List<ModelInfo>, chat: FakeChatStreamRepository): ProviderDetailViewModel {
        val providerRepo = FakeProviderRepository().apply { stored["p1"] = storedProvider() }
        val modelRepo = FakeModelRepository().apply { stored += models }
        return ProviderDetailViewModel(providerRepo, modelRepo, FakeRemoteModelRepository(), chat)
    }

    @Test
    fun `连接测试用指定模型而非第一个聊天模型`() = runTest {
        val chat = FakeChatStreamRepository()
        val vm = vmWith(
            listOf(
                ModelInfo(id = "m1", wireId = "gpt-4o", name = "G4", providerId = "p1"),
                ModelInfo(id = "m2", wireId = "claude-3", name = "C3", providerId = "p1"),
            ),
            chat,
        )
        vm.load("p1")
        vm.onTestConnection("m2")
        assertEquals("claude-3", chat.requests.single().modelId, "用调用方指定的模型")
    }

    @Test
    fun `指定模型无效时回落第一个聊天模型`() = runTest {
        val chat = FakeChatStreamRepository()
        val vm = vmWith(
            listOf(
                ModelInfo(id = "m1", wireId = "gpt-4o", name = "G4", providerId = "p1"),
                ModelInfo(id = "m2", wireId = "img", name = "img", providerId = "p1", type = ModelType.IMAGE),
            ),
            chat,
        )
        vm.load("p1")
        vm.onTestConnection("m2")
        assertEquals("gpt-4o", chat.requests.single().modelId, "指定的不是 CHAT ⇒ 回落第一个 CHAT")
        vm.onTestConnection("已删除的id")
        assertEquals("gpt-4o", chat.requests.last().modelId, "指定的已不存在 ⇒ 同样回落")
    }

    @Test
    fun `pickTestModel 优先指定命中其次第一个聊天模型`() {
        val models = listOf(
            ModelInfo(id = "m1", wireId = "gpt-4o", name = "G4", providerId = "p1"),
            ModelInfo(id = "m2", wireId = "c3", name = "C3", providerId = "p1"),
            ModelInfo(id = "m3", wireId = "img", name = "img", providerId = "p1", type = ModelType.IMAGE),
        )
        assertEquals("m2", pickTestModel(models, "m2")?.id)
        assertEquals("m1", pickTestModel(models, "m3")?.id, "非 CHAT 不接受")
        assertEquals("m1", pickTestModel(models, null)?.id)
        assertEquals("m1", pickTestModel(models, "不存在")?.id)
        assertNull(pickTestModel(emptyList(), "m1"))
    }
}

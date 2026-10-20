package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.ThinkingConfig
import com.mine.minechat.core.model.ThinkingLevel
import com.mine.minechat.core.model.defaultThinking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * [AssistantEditViewModel] 思考字段契约单测（纯 JVM，三仓库全 fake）：
 * 模板改动/重置的「等于协议默认 ⇒ 从 Map 摘键」存储口径（存量助手跟随默认演进的唯一保证）+
 * 删档指针修正（删选中左侧左移 / 选中位被删回落 lastIndex / 单档不动）+ 选中档位越界钳位。
 * update() 相等早退（2026-10-21 修复）：内容不变的编辑（同值/单档删除被拒/等于默认且键本就缺）
 * 零落库——KDoc「同值早退避免重复落库」与实现对齐。
 * assistant 是 asStateFlow 直读；models/providers 只读流不在写路径，免订阅。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantEditViewModelThinkingTest {

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---- fakes：只实现被调成员，其余 TODO()；upsert 语义对齐真仓库（落库后流自动刷新）----

    private class FakeAssistantRepository : AssistantRepository {
        val stored = mutableMapOf<String, Assistant>()
        override val assistants = MutableStateFlow<List<Assistant>>(emptyList())
        val upserts = mutableListOf<Assistant>()
        override suspend fun getById(id: String): Assistant? = stored[id]
        override suspend fun upsert(assistant: Assistant) {
            upserts += assistant
            stored[assistant.id] = assistant
            assistants.value = stored.values.toList()
        }
        override fun assistantsSnapshot(): List<Assistant> { TODO() }
        override suspend fun assistantsNow(): List<Assistant> { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun copy(id: String): Assistant? = TODO()
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> { TODO() }
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeProviderRepository : ProviderRepository {
        override val providers = MutableStateFlow<List<Provider>>(emptyList())
        override suspend fun getById(id: String): Provider? = TODO()
        override suspend fun upsert(provider: Provider) { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun reorder(orderedIds: List<String>) { TODO() }
    }

    /** 组 VM 并载入带思考配置的种子助手（Main 落 Unconfined → load 的 getById 同步完成）。 */
    private fun loadedVm(thinking: Map<ProviderType, ThinkingConfig>): Pair<AssistantEditViewModel, FakeAssistantRepository> {
        val repo = FakeAssistantRepository()
        val vm = AssistantEditViewModel(repo, FakeModelRepository(), FakeProviderRepository())
        repo.stored["e1"] = Assistant(
            id = "e1",
            name = "名",
            avatar = "",
            systemPrompt = "",
            modelId = "m1",
            thinking = thinking,
        )
        vm.load("e1")
        return vm to repo
    }

    /** 非默认 OpenAI 思考配置（模板 "t" ≠ 任何协议默认 ⇒ 摘键口径不被默认值意外命中）。 */
    private fun openAiCfg(levelCount: Int, selected: Int): Map<ProviderType, ThinkingConfig> = mapOf(
        ProviderType.OpenAI to ThinkingConfig(
            template = "t",
            levels = (0 until levelCount).map { ThinkingLevel("档$it", "v$it") },
            selectedIndex = selected,
        ),
    )

    @Test
    fun `思考模板改非默认落键重置回默认则摘键`() = runTest {
        val (vm, repo) = loadedVm(emptyMap())
        vm.onThinkingTemplateChange(ProviderType.OpenAI, "自定义模板")
        assertEquals(
            "自定义模板",
            vm.assistant.value?.thinking?.get(ProviderType.OpenAI)?.template,
            "非默认模板 → 协议键入 Map",
        )
        assertTrue(
            repo.upserts.single().thinking.containsKey(ProviderType.OpenAI),
            "落库带键（缺键 = 请求侧回退该协议默认）",
        )
        vm.onThinkingTemplateReset(ProviderType.OpenAI)
        assertEquals(0, repo.upserts.last().thinking.size, "重置 = 与协议默认相等 ⇒ 从 Map 摘键存空列，存量助手跟随默认演进")
        assertEquals(2, repo.upserts.size, "两次 setter 两次 upsert")
    }

    @Test
    fun `删档指针修正左删左移删尾回落单档不动`() = runTest {
        // ① 3 档选中 1，删其左侧 index=0 → 选中左移一档
        val (a, ar) = loadedVm(openAiCfg(3, 1))
        a.onThinkingDeleteLevel(ProviderType.OpenAI, 0)
        val sa = ar.upserts.single().thinking.getValue(ProviderType.OpenAI)
        assertEquals(listOf("档1", "档2"), sa.levels.map { it.label })
        assertEquals(0, sa.selectedIndex, "删的是选中位左侧 → selected 左移一（对齐原型 removeItem）")
        // ② 3 档选中 2（尾档），删尾 → 回落新 lastIndex
        val (b, br) = loadedVm(openAiCfg(3, 2))
        b.onThinkingDeleteLevel(ProviderType.OpenAI, 2)
        val sb = br.upserts.single().thinking.getValue(ProviderType.OpenAI)
        assertEquals(listOf("档0", "档1"), sb.levels.map { it.label })
        assertEquals(1, sb.selectedIndex, "选中位本身被删 → 回落 levels.lastIndex")
        // ③ 仅剩 1 档 → 内容不动（UI 负责 shake 拒绝），相等早退零落库
        val (c, cr) = loadedVm(openAiCfg(1, 0))
        c.onThinkingDeleteLevel(ProviderType.OpenAI, 0)
        assertEquals(openAiCfg(1, 0), c.assistant.value?.thinking, "单档删除被拒（档位表至少保一档）且内容原样")
        assertTrue(cr.upserts.isEmpty(), "内容不变 → 相等早退，不落库")
    }

    @Test
    fun `选中档位正向越界钳到尾档负向越界钳回默认零落库`() = runTest {
        // 正向越界（未配置思考 → forType 取 OpenAI 默认 4 档）：coerce 到 lastIndex
        val (vm, repo) = loadedVm(emptyMap())
        vm.onThinkingSelect(ProviderType.OpenAI, 99)
        val cfg = repo.upserts.single().thinking.getValue(ProviderType.OpenAI)
        assertEquals(ProviderType.OpenAI.defaultThinking().levels.lastIndex, cfg.selectedIndex, "越界钳到 lastIndex")
        assertEquals(ProviderType.OpenAI.defaultThinking().levels, cfg.levels, "钳位只动选中位，不动档位表")
        // 负向越界 → 钳回 0 = 默认选中位 ⇒ 等于协议默认且键本就缺 ⇒ 相等早退零副作用
        val (vm2, repo2) = loadedVm(emptyMap())
        vm2.onThinkingSelect(ProviderType.OpenAI, -9)
        assertTrue(repo2.upserts.isEmpty(), "钳后内容与当前相等 → 不进状态不落库（零副作用）")
        assertTrue(vm2.assistant.value?.thinking?.isEmpty() == true, "键本就缺，状态原样")
    }
}

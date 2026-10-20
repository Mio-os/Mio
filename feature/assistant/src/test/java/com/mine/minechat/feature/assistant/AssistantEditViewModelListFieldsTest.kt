package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.Provider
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
 * [AssistantEditViewModel] 列表型字段契约单测（纯 JVM，三仓库全 fake）：
 * cardTags / groupOnlyGreetings 切分清洗 + 备用开场白增删改与越界防御。
 * setter 即 upsert（无保存按钮）；update() 无「相等即跳过」短路——越界不改内容
 * 的编辑也照发一次 upsert（按源码实际行为断言，KDoc 的「幂等」指内容可重放、不指跳过写）。
 * assistant 是 asStateFlow 直读；models/providers 只读流不在写路径，免订阅。
 * onImportCard 的 16 字段映射唯一出处 = AssistantCardMapper.overlay（core:domain 已测），此处不重复。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantEditViewModelListFieldsTest {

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

    /** 组 VM 并载入种子助手（Main 落 Unconfined → load 的 getById 同步完成）。 */
    private fun loadedVm(seed: Assistant): Pair<AssistantEditViewModel, FakeAssistantRepository> {
        val repo = FakeAssistantRepository()
        val vm = AssistantEditViewModel(repo, FakeModelRepository(), FakeProviderRepository())
        repo.stored[seed.id] = seed
        vm.load(seed.id)
        return vm to repo
    }

    private fun assistant(
        id: String = "e1",
        cardTags: List<String> = emptyList(),
        groupOnlyGreetings: List<String> = emptyList(),
        alternateGreetings: List<String> = emptyList(),
    ) = Assistant(
        id = id,
        name = "名",
        avatar = "",
        systemPrompt = "",
        modelId = "m1",
        cardTags = cardTags,
        groupOnlyGreetings = groupOnlyGreetings,
        alternateGreetings = alternateGreetings,
    )

    @Test
    fun `标签串按逗号切分trim去空并立即落库`() = runTest {
        val (vm, repo) = loadedVm(assistant())
        vm.onCardTagsChange(" 战斗 , 魔法 ,,治愈 ")
        assertEquals(listOf("战斗", "魔法", "治愈"), vm.assistant.value?.cardTags, "split(',') + trim + 非空过滤")
        assertEquals(listOf("战斗", "魔法", "治愈"), repo.upserts.single().cardTags, "setter 即 upsert（无保存按钮）")
    }

    @Test
    fun `群聊开场白按行切分去空行并落库`() = runTest {
        val (vm, repo) = loadedVm(assistant())
        vm.onGroupGreetingsChange("早\n\n午\n ")
        assertEquals(listOf("早", "午"), vm.assistant.value?.groupOnlyGreetings, "lines() + 空白行过滤")
        assertEquals(listOf("早", "午"), repo.upserts.single().groupOnlyGreetings)
    }

    @Test
    fun `备用开场白追加空串按序号改写删除恰删指定条`() = runTest {
        val (vm, repo) = loadedVm(assistant(alternateGreetings = listOf("一", "二", "三")))
        vm.onAddAlternateGreeting()
        assertEquals(listOf("一", "二", "三", ""), vm.assistant.value?.alternateGreetings, "追加一条空卡片")
        vm.onAlternateGreetingChange(1, "贰")
        assertEquals(listOf("一", "贰", "三", ""), vm.assistant.value?.alternateGreetings, "按序号改单条")
        vm.onDeleteAlternateGreeting(0)
        assertEquals(listOf("贰", "三", ""), vm.assistant.value?.alternateGreetings, "恰删指定序号，其余保序")
        assertEquals(3, repo.upserts.size, "每次 setter 各一次 upsert")
        assertEquals(listOf("贰", "三", ""), repo.upserts.last().alternateGreetings, "落库即当前内存态")
    }

    @Test
    fun `备用开场白越界操作内容不变但照发upsert`() = runTest {
        val (vm, repo) = loadedVm(assistant(alternateGreetings = listOf("一", "二")))
        vm.onAlternateGreetingChange(99, "X")
        vm.onDeleteAlternateGreeting(5)
        assertEquals(listOf("一", "二"), vm.assistant.value?.alternateGreetings, "越界下标不动内容（防御分支原样返回）")
        assertEquals(2, repo.upserts.size, "源码无相等短路：无效编辑也各发一次 upsert（仅内容幂等）")
        assertTrue(repo.upserts.all { it.alternateGreetings == listOf("一", "二") }, "两次落库内容都与内存态一致")
    }
}

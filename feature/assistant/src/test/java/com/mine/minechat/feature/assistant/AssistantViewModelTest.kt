package com.mine.minechat.feature.assistant

import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.assistant.AssistantCardImport
import com.mine.minechat.core.domain.assistant.AssistantDeletion
import com.mine.minechat.core.domain.prompt.card.CharacterCardFields
import com.mine.minechat.core.domain.prompt.card.ParsedCharacterCard
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.MemoryRepository
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.domain.tool.TodoListStore
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.MemoryCategory
import com.mine.minechat.core.model.MemoryConsolidationRun
import com.mine.minechat.core.model.MemoryFile
import com.mine.minechat.core.model.MemoryScope
import com.mine.minechat.core.model.MemoryWriteResult
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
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

// AssistantViewModel 契约单测（纯 JVM，仓库全 fake）：列表映射回退 / 新建与导卡建助手 / 导出文件名。
@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelTest {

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
        override fun assistantsSnapshot(): List<Assistant> = TODO()
        override suspend fun assistantsNow(): List<Assistant> = TODO()
        override suspend fun delete(id: String) { TODO() }
        override suspend fun copy(id: String): Assistant? = TODO()
        override suspend fun assistantConfig(id: String): SessionConfig = SessionConfig()
        override suspend fun updateAssistantConfig(id: String, transform: (SessionConfig) -> SessionConfig) = Unit
    }

    private class FakeModelRepository : ModelRepository {
        override val models = MutableStateFlow<List<ModelInfo>>(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> { TODO() }
        override suspend fun getById(id: String): ModelInfo? = TODO()
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = TODO()
        override suspend fun upsert(model: ModelInfo) { TODO() }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeWorldBookRepository : WorldBookRepository {
        override val globalWorldBooks = MutableStateFlow<List<WorldBook>>(emptyList())
        val books = mutableListOf<WorldBook>()
        override suspend fun ensurePrivateBook(assistantId: String): String = TODO()
        override suspend fun getById(id: String): WorldBook? = TODO()
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> =
            books.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(worldBook: WorldBook) { books += worldBook }
        override suspend fun delete(id: String) { TODO() }
    }

    private class FakeRegexRepository : RegexRepository {
        override val globalScripts = MutableStateFlow<List<RegexScript>>(emptyList())
        val scripts = mutableListOf<RegexScript>()
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = TODO()
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = TODO()
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = TODO()
        override suspend fun getByPreset(presetId: String): List<RegexScript> = TODO()
        override suspend fun getById(id: String): RegexScript? = TODO()
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = TODO()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
            scripts.filter { it.ownerAssistantId == assistantId }
        override suspend fun upsert(script: RegexScript) { scripts += script }
        override suspend fun delete(id: String) { TODO() }
    }

    // AssistantDeletion 构造垫片（delete() 不在测面，成员全 TODO）。
    private class FakeMemoryRepository : MemoryRepository {
        override fun filesFlow(scope: MemoryScope): Flow<List<MemoryFile>> = TODO()
        override suspend fun getFiles(scope: MemoryScope): List<MemoryFile> = TODO()
        override suspend fun getFile(scope: MemoryScope, category: MemoryCategory, name: String): MemoryFile? = TODO()
        override suspend fun writeFile(
            scope: MemoryScope, category: MemoryCategory, name: String, content: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun replaceInFile(
            scope: MemoryScope, category: MemoryCategory, name: String, oldStr: String, newStr: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun appendToFile(
            scope: MemoryScope, category: MemoryCategory, name: String, line: String, ifVersion: String?,
        ): MemoryWriteResult = TODO()
        override suspend fun deleteFile(scope: MemoryScope, category: MemoryCategory, name: String, ifVersion: String?): MemoryWriteResult = TODO()
        override suspend fun updateFileFields(
            scope: MemoryScope, category: MemoryCategory, name: String, newName: String, description: String,
            aliases: List<String>, body: String,
        ): MemoryWriteResult = TODO()
        override suspend fun deleteScopeFiles(scope: MemoryScope) { TODO() }
        override suspend fun setPinned(
            scope: MemoryScope, category: MemoryCategory, name: String, pinned: Boolean,
        ) { TODO() }
        override suspend fun reorder(
            scope: MemoryScope, category: MemoryCategory, orderedNames: List<String>,
        ) { TODO() }
        override suspend fun deleteSessionMemory(sessionId: String) { TODO() }
        override suspend fun deleteGlobalProgressByMessages(messageIds: List<String>) { TODO() }
        override fun runsFlow(scope: MemoryScope): Flow<List<MemoryConsolidationRun>> = TODO()
        override suspend fun clearRuns(scope: MemoryScope) { TODO() }
    }

    // ChatSelection 构造垫片：只实现构造期同步读的 startupSnapshot。
    private class FakeSelectionStore : SelectionStore {
        override val modelId = MutableStateFlow("")
        override val assistantId = MutableStateFlow("")
        override val sessionId = MutableStateFlow("")
        override suspend fun setModelId(id: String) { TODO() }
        override suspend fun setAssistantId(id: String) { TODO() }
        override suspend fun setSessionId(id: String) { TODO() }
        override suspend fun setAssistantAndSession(assistantId: String, sessionId: String) { TODO() }
        override fun startupSnapshot(): StartupSnapshot = StartupSnapshot()
        override fun syncStartupMirror(snapshot: StartupSnapshot) { TODO() }
    }

    private class FakeSessionRepository : SessionRepository {
        override fun observeByAssistant(assistantId: String): Flow<List<ChatSession>> = TODO()
        override fun observeChildren(parentSessionId: String): Flow<List<ChatSession>> = TODO()
        override fun observeMainSessions(): Flow<List<ChatSession>> = TODO()
        override fun observeMemorySessions(parentSessionId: String?): Flow<List<ChatSession>> = TODO()
        override fun observeMemorySessionsOfAssistant(assistantId: String): Flow<List<ChatSession>> = TODO()
        override suspend fun mainSessionIds(): List<String> = TODO()
        override suspend fun sessionIdsOfAssistant(assistantId: String): List<String> = TODO()
        override suspend fun getById(id: String): ChatSession? = TODO()
        override fun observeById(id: String): Flow<ChatSession?> = TODO()
        override suspend fun latestWithMessages(assistantId: String): ChatSession? = TODO()
        override suspend fun upsert(session: ChatSession) { TODO() }
        override suspend fun updateConfig(sessionId: String, transform: (SessionConfig?) -> SessionConfig) { TODO() }
        override suspend fun delete(id: String) { TODO() }
        override suspend fun delete(ids: List<String>) { TODO() }
        override suspend fun setPinned(id: String, pinned: Boolean) { TODO() }
        override suspend fun setPinned(ids: List<String>, pinned: Boolean) { TODO() }
        override suspend fun rename(id: String, title: String) { TODO() }
        override suspend fun touch(id: String) { TODO() }
        override suspend fun sweepOrphanChildren() { TODO() }
        override suspend fun sweepDerivedSessions(cutoff: Long): Int = 0
        override suspend fun sweepEmptySessions(keep: Collection<String>, graceMs: Long) { TODO() }
    }

    // 打开 WhileSubscribed 订阅（stateIn 无订阅者时 uiState.value 停在初值）。
    private fun kotlinx.coroutines.test.TestScope.subscribe(vararg vms: AssistantViewModel) = vms.forEach { vm ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.toList(mutableListOf()) }
    }

    private fun buildVm(
        assistantRepo: FakeAssistantRepository,
        modelRepo: FakeModelRepository,
        worldBookRepo: FakeWorldBookRepository = FakeWorldBookRepository(),
        regexRepo: FakeRegexRepository = FakeRegexRepository(),
    ): AssistantViewModel {
        val deletion = AssistantDeletion(
            assistantRepo, FakeMemoryRepository(), FakeSessionRepository(),
            LayoutAutomationRepository(), TodoListStore(),
            ChatSelection(FakeSelectionStore(), FakeSessionRepository()),
        )
        val cardImport = AssistantCardImport(assistantRepo, worldBookRepo, regexRepo)
        return AssistantViewModel(assistantRepo, modelRepo, worldBookRepo, regexRepo, cardImport, deletion)
    }

    private fun assistant(id: String, name: String, modelId: String) =
        Assistant(id = id, name = name, avatar = "", modelId = modelId)

    private fun model(id: String, name: String, wireId: String = id) =
        ModelInfo(id = id, wireId = wireId, name = name, providerId = "p1")

    private fun card() = ParsedCharacterCard(
        fields = CharacterCardFields(
            name = "Seraphina",
            description = "吸血鬼猎人",
            systemPrompt = "扮演Seraphina",
            tags = listOf("奇幻"),
        ),
        book = null,
        regexScripts = emptyList(),
    )

    @Test
    fun `列表模型名映射回退与内置助手标记`() = runTest {
        val assistantRepo = FakeAssistantRepository().apply {
            listOf(
                assistant(id = "x1", name = "甲", modelId = "m1"), // 绑存在模型
                assistant(id = "x2", name = "乙", modelId = "m9"), // 绑已删模型
                assistant(id = "x3", name = "丙", modelId = "m2"), // 绑空名模型（displayName 回落 wireId）
                assistant(id = DEFAULT_ASSISTANT_ID, name = "内置", modelId = ""),
            ).forEach { stored[it.id] = it }
            assistants.value = stored.values.toList()
        }
        val modelRepo = FakeModelRepository().apply {
            models.value = listOf(model("m1", name = "GPT-4o"), model("m2", name = "", wireId = "gemini-2.5"))
        }
        val vm = buildVm(assistantRepo, modelRepo)
        subscribe(vm)
        val items = vm.uiState.value.assistants.associateBy { it.id }
        assertEquals("GPT-4o", items.getValue("x1").modelName, "绑存在模型 → 取 displayName")
        assertEquals("m9", items.getValue("x2").modelName, "绑已删模型 → 裸 modelId 回退（可读不可解析）")
        assertEquals("gemini-2.5", items.getValue("x3").modelName, "displayName 唯一口径：空名回落 wireId")
        assertEquals(
            listOf(DEFAULT_ASSISTANT_ID),
            vm.uiState.value.assistants.filter { it.isDefault }.map { it.id },
            "isDefault 仅内置助手 id 为真（列表「不可删除」徽标的数据源）",
        )
    }

    @Test
    fun `onCreate默认模型回填空库空串恰一模型取其id`() = runTest {
        val emptyRepo = FakeAssistantRepository()
        val emptyVm = buildVm(emptyRepo, FakeModelRepository())
        var created = ""
        emptyVm.onCreate("新助手甲") { created = it }
        val saved = emptyRepo.upserts.single()
        assertEquals("", saved.modelId, "空模型库 → 落库 modelId 空串（不铸幽灵引用）")
        assertEquals("新助手甲", saved.name)
        assertTrue(saved.id.isNotBlank(), "新行由 VM 铸 UUID")
        assertEquals(saved.id, created, "onCreated 回传的即落库 id（跳转详情用）")
        val oneRepo = FakeAssistantRepository()
        buildVm(oneRepo, FakeModelRepository().apply { models.value = listOf(model("m1", name = "首模型")) })
            .onCreate("甲")
        assertEquals("m1", oneRepo.upserts.single().modelId, "恰一模型 → 默认绑它")
    }

    @Test
    fun `onCreateFromCard按首模型回填空库空串卡字段壳落位`() = runTest {
        val repo = FakeAssistantRepository()
        val worldBookRepo = FakeWorldBookRepository()
        val regexRepo = FakeRegexRepository()
        val vm = buildVm(repo, FakeModelRepository().apply { models.value = listOf(model("m1", name = "首模型")) }, worldBookRepo, regexRepo)
        var created = ""
        vm.onCreateFromCard(card()) { created = it }
        val saved = repo.upserts.single()
        assertEquals("m1", saved.modelId, "有模型 → 首模型 id")
        assertEquals("Seraphina", saved.name, "卡名即助手名（列表展示名同源）")
        assertEquals("扮演Seraphina", saved.mainPromptOverride, "卡的 system_prompt 落位 mainPromptOverride（映射唯一出处）")
        assertEquals(saved.id, created)
        assertTrue(worldBookRepo.books.isEmpty(), "卡无内嵌书 → 不建私有书")
        assertTrue(regexRepo.scripts.isEmpty(), "卡无内嵌正则 → 不落私有脚本")
        val emptyRepo = FakeAssistantRepository()
        buildVm(emptyRepo, FakeModelRepository()).onCreateFromCard(card())
        assertEquals("", emptyRepo.upserts.single().modelId, "空模型库 → modelId 空串")
    }

    @Test
    fun `onExport幽灵id静默存在则回传助手名json`() = runTest {
        val repo = FakeAssistantRepository()
        val vm = buildVm(repo, FakeModelRepository())
        var fileName: String? = null
        vm.onExport("ghost") { fileName = it }
        assertNull(fileName, "getById 未命中 → 早退，onReady 不被调（SAF 选择器不空拉）")
        repo.stored["a1"] = assistant(id = "a1", name = "Alice", modelId = "m1")
        vm.onExport("a1") { fileName = it }
        assertEquals("Alice.json", fileName, "文件名 = 助手名.json（SAF CreateDocument 默认名）")
    }
}

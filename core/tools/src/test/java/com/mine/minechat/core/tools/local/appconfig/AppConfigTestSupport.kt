package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.RegexGroup
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.model.WorldBookEntry
import com.mine.minechat.core.tools.local.FakeAssistantRepository
import com.mine.minechat.core.tools.local.FakeModelRepository
import com.mine.minechat.core.tools.local.FakeSessionRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexGroupRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow

// appconfig 测试夹具：预设 / 世界书 / 正则三组仓库的内存假件（只实现被测路径，其余 TODO）。
// 纪律：假件忠实复刻真仓库的写入语义（upsert 整组重建、delete 走守卫），不为测试好过而阉割。
internal class FakePresetRepository : PresetRepository {
    val byId = mutableMapOf<String, TavernPreset>()
    // 内置预设集合（复刻 PresetRepositoryImpl 的 check 行为）
    var builtinIds: Set<String> = emptySet()
    var lastError: Exception? = null

    override val presets: Flow<List<TavernPreset>> = MutableStateFlow(emptyList())
    override suspend fun getById(id: String): TavernPreset? = byId[id]
    override suspend fun upsert(preset: TavernPreset) {
        byId[preset.id] = preset
    }

    override suspend fun delete(id: String) {
        if (id in builtinIds) throw IllegalStateException("内置预设不可删除（要改请复制一份）")
        byId.remove(id)
    }
}

internal class FakeWorldBookRepository : WorldBookRepository {
    val byId = mutableMapOf<String, WorldBook>()

    override val globalWorldBooks: Flow<List<WorldBook>> =
        MutableStateFlow(emptyList())
    override suspend fun ensurePrivateBook(assistantId: String): String = "book-$assistantId"
    override suspend fun getById(id: String): WorldBook? = byId[id]
    override suspend fun getByIds(ids: List<String>): List<WorldBook> = ids.mapNotNull { byId[it] }
    override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> =
        byId.values.filter { it.ownerAssistantId == assistantId }
    override suspend fun upsert(worldBook: WorldBook) { byId[worldBook.id] = worldBook }

    override suspend fun delete(id: String) {
        val book = byId[id] ?: return
        // 复刻真仓库的守卫：私有书不可单独删
        check(book.ownerAssistantId == null) { "助手私有世界书不可单独删除（随助手一起删除）" }
        byId.remove(id)
    }
}

internal class FakeRegexRepository : RegexRepository {
    val byId = mutableMapOf<String, RegexScript>()

    override val globalScripts: Flow<List<RegexScript>> = flowOf(emptyList())
    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = flowOf(emptyList())
    override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = flowOf(emptyList())
    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = flowOf(emptyList())
    override suspend fun getByPreset(presetId: String): List<RegexScript> =
        byId.values.filter { it.presetId == presetId }
    override suspend fun getById(id: String): RegexScript? = byId[id]
    override suspend fun getByIds(ids: List<String>): List<RegexScript> = ids.mapNotNull { byId[it] }
    override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> =
        byId.values.filter { it.ownerAssistantId == assistantId }
    override suspend fun upsert(script: RegexScript) { byId[script.id] = script }
    override suspend fun delete(id: String) { byId.remove(id) }
}

internal class FakeRegexGroupRepository : RegexGroupRepository {
    val groups = mutableMapOf<String, RegexGroup>()
    override val groupsWithCount: Flow<List<RegexGroup>> = flowOf(emptyList())
    override suspend fun getById(id: String): RegexGroup? = groups[id]
    override suspend fun create(name: String): String {
        val id = "g-${groups.size + 1}"
        groups[id] = RegexGroup(id = id, name = name)
        return id
    }

    override suspend fun rename(id: String, name: String) {
        groups[id]?.let { groups[id] = it.copy(name = name) }
    }

    override suspend fun delete(id: String) { groups.remove(id) }
}

// 全局种子假件（复刻 ConfigRepositoryImpl：缺行 = 出厂默认，读-改-写一跳）
internal class FakeConfigRepository : com.mine.minechat.core.domain.repository.ConfigRepository {
    var seed = com.mine.minechat.core.model.SessionConfig()
    override fun observeGlobal(): Flow<com.mine.minechat.core.model.SessionConfig> =
        MutableStateFlow(seed)

    override suspend fun global(): com.mine.minechat.core.model.SessionConfig = seed
    override suspend fun updateGlobal(transform: (com.mine.minechat.core.model.SessionConfig) -> com.mine.minechat.core.model.SessionConfig) {
        val next = transform(seed)
        if (next != seed) seed = next
    }
}

// 世界书条目夹具
internal fun entry(id: String, title: String, content: String = "") =
    WorldBookEntry(entryId = id, title = title, content = content)

// ---- 共用夹具：依赖包 / 调用上下文 / 工具清单（两个测试类共用，守 300 行硬门） ----
internal fun appConfigTestDeps(
    assistants: FakeAssistantRepository = FakeAssistantRepository(),
    sessions: FakeSessionRepository = FakeSessionRepository(),
    presets: FakePresetRepository = FakePresetRepository(),
    books: FakeWorldBookRepository = FakeWorldBookRepository(),
    regexes: FakeRegexRepository = FakeRegexRepository(),
    groups: FakeRegexGroupRepository = FakeRegexGroupRepository(),
    models: FakeModelRepository = FakeModelRepository(),
    config: FakeConfigRepository = FakeConfigRepository(),
    deleted: MutableList<String> = mutableListOf(),
): AppConfigDeps = AppConfigDeps(
    assistants = assistants,
    sessions = sessions,
    presets = presets,
    worldBooks = books,
    regexes = regexes,
    regexGroups = groups,
    models = models,
    config = config,
    deleteAssistant = { id -> deleted += id; assistants.delete(id) },
    cardImport = com.mine.minechat.core.domain.assistant.AssistantCardImport(assistants, books, regexes),
    selection = null,
)

// 只满足 ToolCallContext.tool 的非空字段（工具体不读它）
private val dummyTool = object : Tool {
    override val definition = ToolDefinition(
        name = "dummy",
        description = "",
        inputSchema = kotlinx.serialization.json.buildJsonObject {},
        source = com.mine.minechat.core.model.ToolSource.LOCAL,
    )

    override suspend fun invoke(arguments: kotlinx.serialization.json.JsonObject, call: ToolCallContext) =
        com.mine.minechat.core.model.ToolResultContent("")
}

internal fun toolCall(sessionId: String = "s1") = ToolCallContext(
    tool = dummyTool,
    name = "x",
    arguments = kotlinx.serialization.json.buildJsonObject {},
    sessionId = sessionId,
    replyId = "r1",
    runSource = com.mine.minechat.core.model.RunSource.USER,
    rootSessionId = sessionId,
)

internal fun allAppConfigTools(d: AppConfigDeps): List<Tool> = appConfigTools(d)

internal fun List<Tool>.byName(name: String): Tool = first { it.definition.name == name }
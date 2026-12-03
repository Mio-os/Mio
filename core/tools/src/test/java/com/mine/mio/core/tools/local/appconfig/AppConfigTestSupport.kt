package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.RegexGroup
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.tools.local.FakeAssistantRepository
import com.mine.mio.core.tools.local.FakeModelRepository
import com.mine.mio.core.tools.local.FakeSessionRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexGroupRepository
import com.mine.mio.core.domain.repository.RegexRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow

// appconfig 测试夹具：预设 / 正则两组仓库的内存假件。
internal class FakePresetRepository : PresetRepository {
    val byId = mutableMapOf<String, TavernPreset>()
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

internal class FakeRegexRepository : RegexRepository {
    val byId = mutableMapOf<String, RegexScript>()

    override val globalScripts: Flow<List<RegexScript>> = flowOf(emptyList())
    override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = flowOf(emptyList())
    override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = flowOf(emptyList())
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

internal class FakeConfigRepository : com.mine.mio.core.domain.repository.ConfigRepository {
    var seed = com.mine.mio.core.model.SessionConfig()
    override fun observeGlobal(): Flow<com.mine.mio.core.model.SessionConfig> =
        MutableStateFlow(seed)

    override suspend fun global(): com.mine.mio.core.model.SessionConfig = seed
    override suspend fun updateGlobal(transform: (com.mine.mio.core.model.SessionConfig) -> com.mine.mio.core.model.SessionConfig) {
        val next = transform(seed)
        if (next != seed) seed = next
    }
}

internal fun appConfigTestDeps(
    assistants: FakeAssistantRepository = FakeAssistantRepository(),
    sessions: FakeSessionRepository = FakeSessionRepository(),
    presets: FakePresetRepository = FakePresetRepository(),
    regexes: FakeRegexRepository = FakeRegexRepository(),
    groups: FakeRegexGroupRepository = FakeRegexGroupRepository(),
    models: FakeModelRepository = FakeModelRepository(),
    config: FakeConfigRepository = FakeConfigRepository(),
    deleted: MutableList<String> = mutableListOf(),
): AppConfigDeps = AppConfigDeps(
    assistants = assistants,
    sessions = sessions,
    presets = presets,
    regexes = regexes,
    regexGroups = groups,
    models = models,
    config = config,
    deleteAssistant = { id -> deleted += id; assistants.delete(id) },
    cardImport = com.mine.mio.core.domain.assistant.AssistantCardImport(assistants, regexes),
    selection = null,
)

// 只满足 ToolCallContext.tool 的非空字段（工具体不读它）
private val dummyTool = object : Tool {
    override val definition = ToolDefinition(
        name = "dummy",
        description = "",
        inputSchema = kotlinx.serialization.json.buildJsonObject {},
        source = com.mine.mio.core.model.ToolSource.LOCAL,
    )

    override suspend fun invoke(arguments: kotlinx.serialization.json.JsonObject, call: ToolCallContext) =
        com.mine.mio.core.model.ToolResultContent("")
}

internal fun toolCall(sessionId: String = "s1") = ToolCallContext(
    tool = dummyTool,
    name = "x",
    arguments = kotlinx.serialization.json.buildJsonObject {},
    sessionId = sessionId,
    replyId = "r1",
    runSource = com.mine.mio.core.model.RunSource.USER,
    rootSessionId = sessionId,
)

internal fun allAppConfigTools(d: AppConfigDeps): List<Tool> = appConfigTools(d)

internal fun List<Tool>.byName(name: String): Tool = first { it.definition.name == name }
package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// [ChatPromptAssembler] 单轨显式预设路线回归：快照绑定 → 内置默认预设兜底、
// 冻结不回溯、config 缺失回退、requireSelectedPreset 缺失可读报错、零 prompt 侧正则改写。
class ChatPromptAssemblerRouteTest {

    internal val userInput = listOf(ChatMessagePart.Text("你好"))

    @Test
    fun `独立助手汇聚历史保留角色顺序且空输入不追加用户消息`() = runBlocking {
        val history = listOf(
            com.mine.mio.core.model.ChatMessage("u", com.mine.mio.core.model.ChatRole.User,
                listOf(ChatMessagePart.Text("你好"))),
            com.mine.mio.core.model.ChatMessage("info", com.mine.mio.core.model.ChatRole.Assistant,
                listOf(ChatMessagePart.Text("【并行信息提取结果】\n【资料】\n已收集的信息"))),
        )
        val result = assembler(presets = builtinOnly()).assemble(assistant(presetId = ""),
            sessionConfig = SessionConfig(presetId = ""), modelWireId = "gpt", history = history, userInput = emptyList())
        assertEquals(listOf("system", "user", "assistant"), result.messages.map { it.role })
        assertEquals("你好", result.messages[1].texts.single())
        assertEquals("【并行信息提取结果】\n【资料】\n已收集的信息", result.messages[2].texts.single())
    }

    // ---- 单路线组合 ----

    @Test
    fun `快照绑定生效压过助手行`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(presetId = "别的"), sessionConfig = SessionConfig(presetId = "p1"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照绑定压过助手行")
    }

    @Test
    fun `未绑预设回落内置默认显式预设并展开助手描述`() = runBlocking {
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(presetId = ""), sessionConfig = SessionConfig(presetId = ""), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.role == "system" && m.texts.any { it.contains("角色描述正文") } }, "空 presetId 应回落内置默认显式预设")
        assertEquals("user", result.messages.last().role)
        assertEquals("你好", result.messages.last().texts.joinToString(""))
    }

    @Test
    fun `悬空预设回落内置默认显式预设不报错`() = runBlocking {
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(presetId = "ghost"), sessionConfig = SessionConfig(presetId = "ghost"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertEquals("user", result.messages.last().role, "悬空引用回落默认显式预设且保留用户输入")
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } })
    }

    @Test
    fun `显式要求必选预设而缺失时可读报错`() = runBlocking {
        val error = runCatching {
            assembler(presets = emptyMap())
                .assemble(
                    assistant(presetId = "ghost"),
                    sessionConfig = SessionConfig(presetId = "ghost"),
                    modelWireId = "gpt",
                    history = emptyList(),
                    userInput = userInput,
                    requireSelectedPreset = true,
                )
        }.exceptionOrNull()
        assertTrue(error is IllegalStateException && error.message?.contains("预设已删除") == true, "requireSelectedPreset 应可读报错")
    }

    @Test
    fun `助手后改不回溯老快照`() = runBlocking {
        val oldConfig = SessionConfig(presetId = "p1")
        val mutatedAssistant = assistant(presetId = "面目全非").copy(regexEnabled = false)
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(mutatedAssistant, sessionConfig = oldConfig, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照冻结：助手改绑定/开关都不回溯")
    }

    @Test
    fun `config 缺失哨兵回退助手当前值`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(presetId = "p1"), sessionConfig = null, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "哨兵回退 = 助手当时值")
    }

    // ---- {{hasTool::*}} 门禁经 assemble 全链 ----

    private val gatedRule = "{{if::{{hasTool::workenv_glob}}::- Use workenv_glob instead of shell find.}}"

    private fun gatedPreset() = TavernPreset(
        id = "p1",
        name = "门禁预设",
        entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", role = "system", systemPrompt = true),
            PresetEntry(
                entryIndex = 1, identifier = "zcodeTools", name = "工具纪律",
                role = "system", content = gatedRule, systemPrompt = true,
            ),
        ),
    )

    @Test
    fun `工具在场门禁经 assemble 放行`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to gatedPreset()))
            .assemble(
                assistant(presetId = "p1"), sessionConfig = SessionConfig(presetId = "p1"),
                modelWireId = "gpt", history = emptyList(), userInput = userInput,
                toolNames = setOf("workenv_glob"),
            )
        assertTrue(
            result.messages.any { m -> m.texts.any { it.contains("Use workenv_glob instead of shell find.") } },
            "assemble(toolNames=) 应透传到宏引擎；实际=${result.messages.map { it.texts }}",
        )
    }

    @Test
    fun `工具缺席门禁经 assemble 塌空`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to gatedPreset()))
            .assemble(
                assistant(presetId = "p1"), sessionConfig = SessionConfig(presetId = "p1"),
                modelWireId = "gpt", history = emptyList(), userInput = userInput,
                toolNames = emptySet(),
            )
        val all = result.messages.joinToString("") { it.texts.joinToString("") }
        assertTrue(!all.contains("workenv_glob"), "工具不在场时不得声明；实际=$all")
        assertTrue(!all.contains("hasTool") && !all.contains("{{"), "不得泄漏宏语法；实际=$all")
    }

    @Test
    fun `不传 toolNames 默认为全关`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to gatedPreset()))
            .assemble(
                assistant(presetId = "p1"), sessionConfig = SessionConfig(presetId = "p1"),
                modelWireId = "gpt", history = emptyList(), userInput = userInput,
            )
        val all = result.messages.joinToString("") { it.texts.joinToString("") }
        assertTrue(!all.contains("workenv_glob"), "缺省应全关；实际=$all")
    }

    @Test
    fun `prefixRevision在配置未变时稳定，修改预设内容后立即变化`() = runBlocking {
        val presets = mutableMapOf("p1" to customPreset("p1"))
        val sut = assembler(presets = presets)
        val a = assistant(presetId = "p1")
        val cfg = SessionConfig(presetId = "p1")

        val r1 = sut.prefixRevision(a, cfg, modelWireId = "gpt-5")
        val r2 = sut.prefixRevision(a, cfg, modelWireId = "gpt-5")
        assertEquals(r1, r2, "未改任何配置与预设时指纹必须相等")

        presets["p1"] = presets.getValue("p1").copy(
            entries = presets.getValue("p1").entries.map {
                if (it.identifier == "main") it.copy(content = "新的主提示词") else it
            },
        )
        val r3 = sut.prefixRevision(a, cfg, modelWireId = "gpt-5")
        assertTrue(r3 != r1, "修改预设条目内容后指纹必须变化以触发单回合解冻重拼")
    }

    // ---- 夹具 ----

    internal fun customPreset(id: String) = TavernPreset(
        id = id,
        name = "自定义预设",
        entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", role = "system", systemPrompt = true),
            PresetEntry(entryIndex = 1, identifier = "charDescription", role = "system", content = "{{description}}"),
        ),
    )

    private fun builtinOnly(): Map<String, TavernPreset> = mapOf(
        BUILTIN_PRESET_ID to DefaultPresetFactory.createMinimal().copy(id = BUILTIN_PRESET_ID, name = "内置默认预设"),
    )

    internal fun assistant(presetId: String) = Assistant(
        id = "a1",
        name = "甲",
        avatar = "",
        modelId = "m1",
        description = "角色描述正文",
        presetId = presetId,
    )

    internal fun assembler(presets: Map<String, TavernPreset>) = ChatPromptAssembler(
        presetRepo = FakePresetRepo(presets),
        settingsRepo = FakeSettingsRepo(),
        modelRepo = FakeModelRepo(),
    )

    private class FakePresetRepo(private val rows: Map<String, TavernPreset>) : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(rows.values.toList())
        override suspend fun getById(id: String): TavernPreset? = rows[id]
        override suspend fun upsert(preset: TavernPreset): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }

    private class FakeSettingsRepo : UserProfileRepository {
        override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
        override fun userProfileSnapshot(): UserProfile = error("unused")
        override suspend fun setProfileName(name: String): Unit = error("unused")
        override suspend fun setProfileAvatar(avatar: String): Unit = error("unused")
        override suspend fun setProfilePersona(persona: String): Unit = error("unused")
    }

    private class FakeModelRepo : ModelRepository {
        override val models: Flow<List<ModelInfo>> get() = error("unused")
        override fun modelsSnapshot(): List<ModelInfo> = error("unused")
        override suspend fun getById(id: String): ModelInfo? = null
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = error("unused")
        override suspend fun upsert(model: ModelInfo): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }
}

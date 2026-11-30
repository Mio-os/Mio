package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.RegexRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.WorldBookRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RegexScript
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// [ChatPromptAssembler] 单组装路线回归（#73 提示词工程统一）：载荷两层（快照绑定 → 内置兜底）、
// 冻结不回溯、config 缺失回退、内置缺失 = 工程事故（可读报错非静默），仓库全 fake。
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


    @Test
    fun `发送只使用当前预设内置正则而无需绑定组`() = runBlocking {
        val base = DefaultPresetFactory.createMinimal()
        val rules = listOf("p1", "p2").map { id ->
            RegexScript(id, id, presetId = id, findRegex = "你好", replaceString = id,
                placement = listOf(com.mine.mio.core.model.RegexPlacement.USER_INPUT))
        }
        val runner = assembler(rules.associate { it.id to base.copy(id = it.id) }, rules)
        for (rule in rules) {
            val result = runner.assemble(assistant(presetId = rule.id), SessionConfig(presetId = rule.id),
                modelWireId = "gpt", history = emptyList(), userInput = userInput)
            assertEquals(rule.id, result.messages.last().texts.single())
        }
    }

    // ---- 单路线组合 ----

    @Test
    fun `快照绑定生效压过助手行`() = runBlocking {
        // 会话快照自带绑定（与助手行不同）——会话级换预设的分叉面
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(presetId = "别的"), sessionConfig = SessionConfig(presetId = "p1"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照绑定压过助手行")
    }

    @Test
    fun `未绑预设走标准 Agent 无预设管线并注入助手系统说明`() = runBlocking {
        // 未绑定预设（presetId=""）不再强行回退内置预设，直接走标准 Agent 管线
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(presetId = ""), sessionConfig = SessionConfig(presetId = ""), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.role == "system" && m.texts.any { it.contains("角色描述正文") } }, "无预设模式应将助手 description 作为系统前缀")
        assertEquals("user", result.messages.last().role)
        assertEquals("你好", result.messages.last().texts.joinToString(""))
    }

    @Test
    fun `悬空预设视为未绑定回落标准 Agent 不报错`() = runBlocking {
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(presetId = "ghost"), sessionConfig = SessionConfig(presetId = "ghost"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertEquals("user", result.messages.last().role, "悬空引用回落标准 Agent 且保留用户输入")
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

    // #47 核心断言：助手行后改不回溯老快照会话的产出（冻结 = 零引用的行为面证明）。
    @Test
    fun `助手后改不回溯老快照`() = runBlocking {
        val oldConfig = SessionConfig(presetId = "p1")
        val mutatedAssistant = assistant(presetId = "面目全非").copy(worldBookEnabled = false, regexEnabled = false)
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(mutatedAssistant, sessionConfig = oldConfig, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照冻结：助手改绑定/开关都不回溯")
    }

    // config 缺失（新聊天/坏 JSON 哨兵）⇒ 助手当前值回退一次。
    @Test
    fun `config 缺失哨兵回退助手当前值`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(presetId = "p1"), sessionConfig = null, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "哨兵回退 = 助手当时值")
    }

    // ---- {{hasTool::*}} 门禁经 assemble 全链（2026-11-14）----
    // 覆盖此前唯一没测到的接缝：assemble(toolNames=) → configOf → PromptBuilder，
    // 而不只是 PromptBuilder.build(PipelineConfig(toolNames=)) 那一层。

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
        // 旧调用方（未接线 / 未升级）零改动 = 门禁全关，绝不因缺省而误开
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

    // 自定义预设夹具：main 覆盖位 + charDescription 宏站位条目（注入判据）。
    internal fun customPreset(id: String) = TavernPreset(
        id = id,
        name = "自定义预设",
        entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", role = "system", systemPrompt = true),
            PresetEntry(entryIndex = 1, identifier = "charDescription", role = "system", content = "{{description}}"),
        ),
    )

    // 内置默认预设夹具：DefaultPresetFactory.createMinimal() 内容换 id，作回落对拍基准。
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

    internal fun assembler(presets: Map<String, TavernPreset>, rules: List<RegexScript> = emptyList()) = ChatPromptAssembler(
        presetRepo = FakePresetRepo(presets),
        worldBookRepo = FakeWorldBookRepo(),
        regexRepo = FakeRegexRepo(rules),
        settingsRepo = FakeSettingsRepo(),
        modelRepo = FakeModelRepo(),
    )

    private class FakePresetRepo(private val rows: Map<String, TavernPreset>) : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = MutableStateFlow(rows.values.toList())
        override suspend fun getById(id: String): TavernPreset? = rows[id]
        override suspend fun upsert(preset: TavernPreset): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }

    private class FakeWorldBookRepo : WorldBookRepository {
        override val globalWorldBooks: Flow<List<WorldBook>> get() = error("unused")
        override suspend fun ensurePrivateBook(assistantId: String): String = error("unused")
        override suspend fun getById(id: String): WorldBook? = error("unused")
        override suspend fun getByIds(ids: List<String>): List<WorldBook> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<WorldBook> = emptyList()
        override suspend fun upsert(worldBook: WorldBook): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }

    private class FakeRegexRepo(private val rules: List<RegexScript>) : RegexRepository {
        override val globalScripts: Flow<List<RegexScript>> get() = error("unused")
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = error("unused")
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = error("unused")
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = error("unused")
        override suspend fun getByPreset(presetId: String): List<RegexScript> = rules.filter { it.presetId == presetId }
        override suspend fun getById(id: String): RegexScript? = error("unused")
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }

    // 只真实现 userProfile（assemble 唯一消费面）；其余成员零消费即 error。
    private class FakeSettingsRepo : SettingsRepository {
        override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
        override val themeSettings: Flow<com.mine.mio.core.model.ThemeSettings> get() = error("unused")
        override fun themeSettingsSnapshot(): com.mine.mio.core.model.ThemeSettings = error("unused")
        override val effectSettings: Flow<com.mine.mio.core.model.EffectSettings> get() = error("unused")
        override fun effectSettingsSnapshot(): com.mine.mio.core.model.EffectSettings = error("unused")
        override val preferenceSettings: Flow<com.mine.mio.core.model.PreferenceSettings> get() = error("unused")
        override fun preferenceSettingsSnapshot(): com.mine.mio.core.model.PreferenceSettings = error("unused")
        override fun userProfileSnapshot(): UserProfile = error("unused")
        override val fontSettings: Flow<com.mine.mio.core.model.FontSettings> get() = error("unused")
        override val crashAutoLogEnabled: Flow<Boolean> get() = error("unused")
        override suspend fun setColorMode(mode: com.mine.mio.core.model.ColorMode): Unit = error("unused")
        override suspend fun setThemeId(id: String): Unit = error("unused")
        override suspend fun setDynamicColor(enabled: Boolean): Unit = error("unused")
        override suspend fun createCustomTheme(theme: com.mine.mio.core.model.CustomTheme): Unit = error("unused")
        override suspend fun updateCustomTheme(theme: com.mine.mio.core.model.CustomTheme): Boolean = error("unused")
        override suspend fun deleteCustomTheme(id: String): Unit = error("unused")
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = error("unused")
        override suspend fun setSidebarMode(mode: com.mine.mio.core.model.SidebarMode): Unit = error("unused")
        override suspend fun setScrollBounce(enabled: Boolean): Unit = error("unused")
        override suspend fun setAvatarSurge(enabled: Boolean): Unit = error("unused")
        override suspend fun setMarkdown(enabled: Boolean): Unit = error("unused")
        override suspend fun setLatex(enabled: Boolean): Unit = error("unused")
        override suspend fun setMermaid(enabled: Boolean): Unit = error("unused")
        override suspend fun setHtml(enabled: Boolean): Unit = error("unused")
        override suspend fun setAutoScroll(enabled: Boolean): Unit = error("unused")
        override suspend fun setHaptic(enabled: Boolean): Unit = error("unused")
        override suspend fun setNavButton(enabled: Boolean): Unit = error("unused")
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = error("unused")
        override suspend fun setUserAvatar(enabled: Boolean): Unit = error("unused")
        override suspend fun setMessageBubble(enabled: Boolean): Unit = error("unused")
        override suspend fun setAssistantHeader(display: com.mine.mio.core.model.AssistantHeaderDisplay): Unit = error("unused")
        override suspend fun setDateTime(enabled: Boolean): Unit = error("unused")
        override suspend fun setTokenStats(enabled: Boolean): Unit = error("unused")
        override suspend fun setHttpBody(enabled: Boolean): Unit = error("unused")
        override suspend fun setProfileName(name: String): Unit = error("unused")
        override suspend fun setProfileAvatar(avatar: String): Unit = error("unused")
        override suspend fun setProfilePersona(persona: String): Unit = error("unused")
        override suspend fun setFontGroupId(id: String): Unit = error("unused")
        override suspend fun setCustomFontGroups(groups: List<com.mine.mio.core.model.CustomFontGroup>): Unit = error("unused")
        override suspend fun setFontSize(size: Int): Unit = error("unused")
        override suspend fun setFontWeight(weight: Int): Unit = error("unused")
        override suspend fun setCrashAutoLogEnabled(enabled: Boolean): Unit = error("unused")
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

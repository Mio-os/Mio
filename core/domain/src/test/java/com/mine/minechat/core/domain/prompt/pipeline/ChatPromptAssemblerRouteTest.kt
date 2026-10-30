package com.mine.minechat.core.domain.prompt.pipeline

import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.repository.ModelRepository
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.RegexRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.domain.repository.WorldBookRepository
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.PromptMode
import com.mine.minechat.core.model.RegexScript
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.UserProfile
import com.mine.minechat.core.model.WorldBook
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [ChatPromptAssembler] 路线组合回归（#47 快照制重写；方案 D2——「模式 × 绑定」在**分叉层**钉死，
 * [PromptRouteResolverTest] 钉纯函数半边）。分叉判据 = **角色描述槽**（charDescription 只在预设路线
 * 展开）+ 首条 system 内容；仓库全部 fake（JVM 零 Android）。
 *
 * 钉的契约：
 *  1. `SIMPLE + 已绑` ⇒ 零注入（绑定不消费——绑着也算废值，铁律 → st-boundary.md §1 第 5 条）；
 *  2. `PRESET + 快照绑定` ⇒ 该预设生效（**会话级换预设**数据面，A3）；
 *  3. `PRESET + 未绑/悬空` ⇒ 回落内置默认预设（DefaultPresetFactory 同源内容，对拍基准）；
 *  4. `PRESET + 内置缺失`（工程事故）⇒ 空注入 = 与 SIMPLE 同构产出，**绝不静默换别的默认值**；
 *  5. **冻结不回溯**（#47 核心断言）：助手行改得面目全非，老快照会话的产出**一条不变**；
 *  6. config 缺失（新聊天/坏 JSON 哨兵）⇒ 助手当前值回退一次。
 */
class ChatPromptAssemblerRouteTest {

    private val userInput = listOf(ChatMessagePart.Text("你好"))

    // ---- 组合 ----

    @Test
    fun `SIMPLE 且已绑不消费`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(PromptMode.SIMPLE, presetId = "p1"), sessionConfig = SessionConfig(promptMode = PromptMode.SIMPLE, presetId = "p1"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        // 简单路线：恰 [system(助手系统提示), user(输入)]——描述槽不展开、预设条目一条不进
        assertEquals(2, result.messages.size)
        assertEquals("system", result.messages.first().role)
        assertEquals("系统提示", result.messages.first().texts.joinToString(""))
        assertTrue(result.messages.none { m -> m.texts.any { it.contains("角色描述正文") } }, "SIMPLE 下绑定不消费")
    }

    @Test
    fun `PRESET 快照绑定生效`() = runBlocking {
        // 会话快照自带绑定（与助手行不同）——会话级换预设（A3）的分叉面
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(PromptMode.SIMPLE, presetId = "别的"), sessionConfig = SessionConfig(promptMode = PromptMode.PRESET, presetId = "p1"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照绑定压过助手行")
    }

    @Test
    fun `PRESET 未绑回落内置`() = runBlocking {
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(PromptMode.PRESET, presetId = ""), sessionConfig = SessionConfig(promptMode = PromptMode.PRESET, presetId = ""), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "空绑定回落内置默认预设")
    }

    @Test
    fun `PRESET 悬空回落内置`() = runBlocking {
        // 快照绑定的预设已被删除（fake 库查不到 ghost）⇒ 视为未绑定下沉到内置
        val result = assembler(presets = builtinOnly())
            .assemble(assistant(PromptMode.PRESET, presetId = "ghost"), sessionConfig = SessionConfig(promptMode = PromptMode.PRESET, presetId = "ghost"), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "悬空引用下沉内置默认预设")
    }

    @Test
    fun `PRESET 内置缺失工程事故空注入`() = runBlocking {
        // 播种失败/行损坏 = fake 库空无一物：空注入与 SIMPLE 同构，绝不静默换别的默认值
        val result = assembler(presets = emptyMap())
            .assemble(assistant(PromptMode.PRESET, presetId = ""), sessionConfig = SessionConfig(promptMode = PromptMode.PRESET, presetId = ""), modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertEquals("system", result.messages.first().role)
        assertEquals("系统提示", result.messages.first().texts.joinToString(""))
        assertTrue(result.messages.none { m -> m.texts.any { it.contains("角色描述正文") } }, "内置缺失 = 空注入非默认值兜底")
    }

    /** #47 核心断言：助手行改得面目全非，老快照会话的产出一条不变（冻结 = 零引用的行为面证明）。 */
    @Test
    fun `助手后改不回溯老快照`() = runBlocking {
        val oldConfig = SessionConfig(promptMode = PromptMode.PRESET, presetId = "p1")
        val mutatedAssistant = assistant(PromptMode.SIMPLE, presetId = "面目全非").copy(worldBookEnabled = false, regexEnabled = false)
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(mutatedAssistant, sessionConfig = oldConfig, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "快照冻结：助手改模式/绑定/开关都不回溯")
    }

    /** config 缺失（新聊天/坏 JSON 哨兵）⇒ 助手当前值回退一次（非活继承后门：正常建行即定型）。 */
    @Test
    fun `config 缺失哨兵回退助手当前值`() = runBlocking {
        val result = assembler(presets = mapOf("p1" to customPreset("p1")))
            .assemble(assistant(PromptMode.PRESET, presetId = "p1"), sessionConfig = null, modelWireId = "gpt", history = emptyList(), userInput = userInput)
        assertTrue(result.messages.any { m -> m.texts.any { it.contains("角色描述正文") } }, "哨兵回退 = 助手当时值")
    }

    // ---- 夹具 ----

    /** 自定义预设：main（覆盖位）+ charDescription marker 槽（分叉判据）。 */
    private fun customPreset(id: String) = TavernPreset(
        id = id,
        name = "自定义预设",
        entries = listOf(
            PresetEntry(entryIndex = 0, identifier = "main", role = "system", systemPrompt = true),
            PresetEntry(entryIndex = 1, identifier = "charDescription", role = "system", marker = true),
        ),
    )

    /** 内置默认预设（播种同源：DefaultPresetFactory 内容换 id——12 槽位含 charDescription marker）。 */
    private fun builtinOnly(): Map<String, TavernPreset> = mapOf(
        BUILTIN_PRESET_ID to DefaultPresetFactory.create().copy(id = BUILTIN_PRESET_ID, name = "内置默认预设"),
    )

    private fun assistant(mode: PromptMode, presetId: String) = Assistant(
        id = "a1",
        name = "甲",
        avatar = "",
        systemPrompt = "系统提示",
        modelId = "m1",
        description = "角色描述正文",
        promptMode = mode,
        presetId = presetId,
    )

    private fun assembler(presets: Map<String, TavernPreset>) = ChatPromptAssembler(
        presetRepo = FakePresetRepo(presets),
        worldBookRepo = FakeWorldBookRepo(),
        regexRepo = FakeRegexRepo(),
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

    private class FakeRegexRepo : RegexRepository {
        override val globalScripts: Flow<List<RegexScript>> get() = error("unused")
        override fun observeByOwner(assistantId: String): Flow<List<RegexScript>> = error("unused")
        override fun observeByPreset(presetId: String): Flow<List<RegexScript>> = error("unused")
        override fun observeByGroup(groupId: String): Flow<List<RegexScript>> = error("unused")
        override suspend fun getByPreset(presetId: String): List<RegexScript> = emptyList()
        override suspend fun getById(id: String): RegexScript? = error("unused")
        override suspend fun getByIds(ids: List<String>): List<RegexScript> = emptyList()
        override suspend fun getPrivateForAssistant(assistantId: String): List<RegexScript> = emptyList()
        override suspend fun upsert(script: RegexScript): Unit = error("unused")
        override suspend fun delete(id: String): Unit = error("unused")
    }

    /** 只真实现 userProfile（assemble 唯一消费面）；其余成员零消费即 error。 */
    private class FakeSettingsRepo : SettingsRepository {
        override val userProfile: Flow<UserProfile> = MutableStateFlow(UserProfile())
        override val themeSettings: Flow<com.mine.minechat.core.model.ThemeSettings> get() = error("unused")
        override fun themeSettingsSnapshot(): com.mine.minechat.core.model.ThemeSettings = error("unused")
        override val effectSettings: Flow<com.mine.minechat.core.model.EffectSettings> get() = error("unused")
        override fun effectSettingsSnapshot(): com.mine.minechat.core.model.EffectSettings = error("unused")
        override val preferenceSettings: Flow<com.mine.minechat.core.model.PreferenceSettings> get() = error("unused")
        override fun preferenceSettingsSnapshot(): com.mine.minechat.core.model.PreferenceSettings = error("unused")
        override fun userProfileSnapshot(): UserProfile = error("unused")
        override val fontSettings: Flow<com.mine.minechat.core.model.FontSettings> get() = error("unused")
        override val crashAutoLogEnabled: Flow<Boolean> get() = error("unused")
        override suspend fun setColorMode(mode: com.mine.minechat.core.model.ColorMode): Unit = error("unused")
        override suspend fun setThemeId(id: String): Unit = error("unused")
        override suspend fun setDynamicColor(enabled: Boolean): Unit = error("unused")
        override suspend fun setCustomThemes(themes: List<com.mine.minechat.core.model.CustomTheme>): Unit = error("unused")
        override suspend fun setMessageAnimation(enabled: Boolean): Unit = error("unused")
        override suspend fun setGlassBlur(enabled: Boolean): Unit = error("unused")
        override suspend fun setSidebarMode(mode: com.mine.minechat.core.model.SidebarMode): Unit = error("unused")
        override suspend fun setChatHeaderStyle(style: com.mine.minechat.core.model.ChatHeaderStyle): Unit = error("unused")
        override suspend fun setScrollBounce(enabled: Boolean): Unit = error("unused")
        override suspend fun setAvatarSurge(enabled: Boolean): Unit = error("unused")
        override suspend fun setMarkdown(enabled: Boolean): Unit = error("unused")
        override suspend fun setLatex(enabled: Boolean): Unit = error("unused")
        override suspend fun setMermaid(enabled: Boolean): Unit = error("unused")
        override suspend fun setHtml(enabled: Boolean): Unit = error("unused")
        override suspend fun setRichHtml(enabled: Boolean): Unit = error("unused")
        override suspend fun setAutoScroll(enabled: Boolean): Unit = error("unused")
        override suspend fun setHaptic(enabled: Boolean): Unit = error("unused")
        override suspend fun setNavButton(enabled: Boolean): Unit = error("unused")
        override suspend fun setRestoreLastSession(enabled: Boolean): Unit = error("unused")
        override suspend fun setUserAvatar(enabled: Boolean): Unit = error("unused")
        override suspend fun setMessageBubble(enabled: Boolean): Unit = error("unused")
        override suspend fun setAssistantHeader(display: com.mine.minechat.core.model.AssistantHeaderDisplay): Unit = error("unused")
        override suspend fun setDateTime(enabled: Boolean): Unit = error("unused")
        override suspend fun setTokenStats(enabled: Boolean): Unit = error("unused")
        override suspend fun setFoldThinking(enabled: Boolean): Unit = error("unused")
        override suspend fun setHttpBody(enabled: Boolean): Unit = error("unused")
        override suspend fun setProfileName(name: String): Unit = error("unused")
        override suspend fun setProfileAvatar(avatar: String): Unit = error("unused")
        override suspend fun setProfilePersona(persona: String): Unit = error("unused")
        override suspend fun setFontGroupId(id: String): Unit = error("unused")
        override suspend fun setCustomFontGroups(groups: List<com.mine.minechat.core.model.CustomFontGroup>): Unit = error("unused")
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

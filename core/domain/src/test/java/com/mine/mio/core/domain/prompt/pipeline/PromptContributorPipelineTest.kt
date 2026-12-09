package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.harness.HarnessContext
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.macro.SkillMacroProvider
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.model.SkillFileEntry
import com.mine.mio.core.model.SkillSummary
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

// 单轨显式预设 + PromptContributor + MacroProviderRegistry + KV 静态前缀指纹回归单测。
class PromptContributorPipelineTest {

    @Test
    fun `单轨默认显式预设展开注册业务宏并按静态前缀与动态尾部拼装贡献者`() = runBlocking {
        val root = HarnessContext.root()
        root.pipelineRegistry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.static_rules"
                override val priority = 50
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("rules", "遵循简洁输出规范", PromptSlot.STATIC_PREFIX),
                )
            },
        )
        root.pipelineRegistry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.dynamic_hint"
                override val priority = 150
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("hint", "本轮聚焦：${context.userInputText}", PromptSlot.DYNAMIC_TAIL),
                )
            },
        )
        root.macroProviders.register(SkillMacroProvider(fakeSkills("code-review", "代码审查技能")))

        val assembler = ChatPromptAssembler(
            settingsRepo = fakeSettings(),
            modelRepo = fakeModels(),
            pipelineRegistry = root.pipelineRegistry,
            macroProvidersProvider = { root.macroProviders },
        )
        val history = listOf(
            ChatMessage("u0", ChatRole.User, listOf(ChatMessagePart.Text("上文"))),
            ChatMessage("a0", ChatRole.Assistant, listOf(ChatMessagePart.Text("收到"))),
        )
        val result = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Coder", avatar = "", description = "资深工程师"),
            sessionConfig = SessionConfig(knowledgeBaseId = "kb1"),
            modelWireId = "gpt",
            history = history,
            userInput = listOf(ChatMessagePart.Text("修一下 bug")),
            sessionId = "s1",
            beforeRunKnowledge = { _, _ -> error("未摆 {{knowledge_retrieval}} 宏时不得隐式触发知识库检索") },
        )

        val texts = result.messages.map { it.role to it.texts.joinToString("") }
        assertTrue(texts.any { it.first == "system" && it.second.contains("遵循简洁输出规范") })
        assertTrue(texts.any { it.first == "system" && it.second.contains("资深工程师") })
        assertTrue(texts.any { it.first == "system" && it.second.contains("code-review") }, "默认显式预设包含 {{skill}} 宏应按需展开")
        assertTrue(texts.contains("user" to "上文"))
        assertTrue(texts.contains("assistant" to "收到"))
        assertTrue(texts.contains("user" to "修一下 bug"))
        assertEquals("system" to "本轮聚焦：修一下 bug", texts.last())
    }

    @Test
    fun `显式预设模式下未声明宏不注入技能目录，作用域贡献者卸载后即失效`() = runBlocking {
        val root = HarnessContext.root()
        root.pipelineRegistry.registerPromptContributor(ProjectSkillHistoryContributor())
        root.macroProviders.register(SkillMacroProvider(fakeSkills("only-when-macro-used", "不声明宏不注入")))
        val runHandle = root.pipelineRegistry.registerPromptContributor(
            object : PromptContributor {
                override val id = "run.injected"
                override val priority = 20
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("run_ctx", "本次运行额外说明", PromptSlot.STATIC_PREFIX),
                    PromptSection("run_tail", "本次运行尾部提醒", PromptSlot.DYNAMIC_TAIL),
                )
            },
            scope = HookScope.Run("run-1"),
        )
        val noSkillPreset = TavernPreset(
            id = "custom_no_skill",
            name = "无技能宏预设",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "main", role = "system", content = "纯主提示"),
                PresetEntry(entryIndex = 1, identifier = "chatHistory", marker = true),
            ),
        )

        val assembler = ChatPromptAssembler(
            presetRepo = fakePresets(
                mapOf(
                    BUILTIN_PRESET_ID to DefaultPresetFactory.createMinimal(),
                    "custom_no_skill" to noSkillPreset,
                ),
            ),
            settingsRepo = fakeSettings(),
            modelRepo = fakeModels(),
            pipelineRegistry = root.pipelineRegistry,
            macroProvidersProvider = { root.macroProviders },
        )
        val history = listOf(
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Tool(name = "skill", content = "${PROJECT_SKILL_RESULT_PREFIX}秘密正文", toolCallId = "tc1")),
            ),
        )
        val withRun = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Mio", avatar = ""),
            sessionConfig = SessionConfig(presetId = "custom_no_skill"),
            modelWireId = "gpt",
            history = history,
            userInput = listOf(ChatMessagePart.Text("继续")),
            sessionId = "s1",
            runId = "run-1",
        )
        val allText = withRun.messages.joinToString("\n") { it.texts.joinToString("") }
        assertTrue(allText.contains("本次运行额外说明"))
        assertTrue(allText.contains("本次运行尾部提醒"))
        assertFalse(allText.contains("only-when-macro-used"), "自定义预设未声明 {{skill}} 时绝不隐式注入")
        assertTrue(allText.contains("项目 Skill 正文只用于激活它的运行。"))
        assertFalse(allText.contains("秘密正文"))

        val firstNonSystem = withRun.messages.indexOfFirst { it.role != "system" }
        val runPrefixIdx = withRun.messages.indexOfFirst { it.texts.any { t -> t.contains("本次运行额外说明") } }
        assertTrue(runPrefixIdx in 0 until firstNonSystem)

        // 卸载/清作用域后立刻不再生效
        runHandle.unregister()
        val afterUnregister = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Mio", avatar = ""),
            sessionConfig = SessionConfig(presetId = "custom_no_skill"),
            modelWireId = "gpt",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("继续")),
            sessionId = "s1",
            runId = "run-1",
        )
        assertFalse(afterUnregister.messages.any { m -> m.texts.any { it.contains("本次运行额外说明") } })
    }

    @Test
    fun `prefixRevision 感知静态贡献者版本变化并忽略动态贡献者`() = runBlocking {
        var staticVersion = 1
        var dynamicTick = 1
        val registry = TurnPipelineRegistry()
        registry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.static_ver"
                override suspend fun prefixRevision(
                    sessionId: String?,
                    assistant: Assistant,
                    config: SessionConfig,
                    modelWireId: String,
                ): Any = staticVersion
            },
        )
        registry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.dynamic_no_rev"
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("tick", "t=$dynamicTick", PromptSlot.DYNAMIC_TAIL),
                )
            },
        )
        val assembler = ChatPromptAssembler(
            settingsRepo = fakeSettings(),
            modelRepo = fakeModels(),
            pipelineRegistry = registry,
        )
        val a = Assistant(id = "a1", name = "Mio", avatar = "")
        val rev1 = assembler.prefixRevision(a, SessionConfig(), "gpt", sessionId = "s1")
        dynamicTick = 99
        val rev2 = assembler.prefixRevision(a, SessionConfig(), "gpt", sessionId = "s1")
        assertEquals(rev1, rev2, "动态贡献者返回 null 不得击穿静态前缀指纹")

        staticVersion = 2
        val rev3 = assembler.prefixRevision(a, SessionConfig(), "gpt", sessionId = "s1")
        assertNotEquals(rev1, rev3, "静态贡献者指纹变更必须触发重拼")
    }

    private fun fakeSettings(): UserProfileRepository = java.lang.reflect.Proxy.newProxyInstance(
        UserProfileRepository::class.java.classLoader,
        arrayOf(UserProfileRepository::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getUserProfile" -> MutableStateFlow(UserProfile(name = "User"))
            else -> error("unused: ${method.name}")
        }
    } as UserProfileRepository

    private fun fakeModels(): ModelRepository = object : ModelRepository {
        override val models: Flow<List<ModelInfo>> = flowOf(emptyList())
        override fun modelsSnapshot(): List<ModelInfo> = emptyList()
        override suspend fun getById(id: String): ModelInfo? = null
        override suspend fun getByProvider(providerId: String): List<ModelInfo> = emptyList()
        override suspend fun upsert(model: ModelInfo) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun fakePresets(map: Map<String, TavernPreset>): PresetRepository = object : PresetRepository {
        override val presets: Flow<List<TavernPreset>> = flowOf(map.values.toList())
        override suspend fun getById(id: String): TavernPreset? = map[id]
        override suspend fun upsert(preset: TavernPreset) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun fakeSkills(name: String, desc: String): SkillRepository = object : SkillRepository {
        private val item = SkillSummary(name = name, description = desc, fileCount = 1, hasSkillMd = true, lastModifiedMillis = 1L)
        override suspend fun list(): ListSkillResult = ListSkillResult(listOf(item))
        override suspend fun create(name: String): Boolean = false
        override fun skillMdTemplate(skillName: String): String = ""
        override suspend fun delete(name: String): Boolean = false
        override suspend fun tree(name: String, relPath: String): List<SkillFileEntry>? = null
        override suspend fun readText(name: String, relPath: String): String? = null
        override suspend fun writeText(name: String, relPath: String, content: String): Boolean = false
        override suspend fun createFolder(name: String, relPath: String): Boolean = false
        override suspend fun deleteEntry(name: String, relPath: String): Boolean = false
        override val errorMessage: String? = null
    }
}

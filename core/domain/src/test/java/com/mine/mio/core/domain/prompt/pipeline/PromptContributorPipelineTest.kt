package com.mine.mio.core.domain.prompt.pipeline

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.mio.core.domain.repository.ListSkillResult
import com.mine.mio.core.domain.repository.ModelRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.domain.repository.SkillRepository
import com.mine.mio.core.domain.workspace.PROJECT_SKILL_RESULT_PREFIX
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatMessage
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.ModelInfo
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

// PromptContributor 开放提示词扩展点 + 纯 Agent 无预设拼装 + KV 静态前缀指纹回归单测。
class PromptContributorPipelineTest {

    @Test
    fun `纯 Agent 无预设模式不依赖 ST 仓库且按静态前缀与动态尾部拼装贡献者`() = runBlocking {
        val registry = TurnPipelineRegistry()
        registry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.static_rules"
                override val priority = 50
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("rules", "遵循简洁输出规范", PromptSlot.STATIC_PREFIX),
                )
            },
        )
        registry.registerPromptContributor(
            object : PromptContributor {
                override val id = "ext.dynamic_hint"
                override val priority = 150
                override suspend fun contribute(context: PromptContributionContext) = listOf(
                    PromptSection("hint", "本轮聚焦：${context.userInputText}", PromptSlot.DYNAMIC_TAIL),
                )
            },
        )
        registry.registerPromptContributor(PresetlessSkillCatalogContributor(fakeSkills("code-review", "代码审查技能")))

        val assembler = ChatPromptAssembler(
            settingsRepo = fakeSettings(),
            modelRepo = fakeModels(),
            pipelineRegistry = registry,
        )
        val history = listOf(
            ChatMessage("u0", ChatRole.User, listOf(ChatMessagePart.Text("上文"))),
            ChatMessage("a0", ChatRole.Assistant, listOf(ChatMessagePart.Text("收到"))),
        )
        val result = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Coder", avatar = "", modelId = "m1", description = "资深工程师"),
            sessionConfig = SessionConfig(knowledgeBaseId = "kb1"),
            modelWireId = "gpt",
            history = history,
            userInput = listOf(ChatMessagePart.Text("修一下 bug")),
            sessionId = "s1",
            beforeRunKnowledge = { _, q -> "知识库命中:$q" },
        )

        val texts = result.messages.map { it.role to it.texts.joinToString("") }
        assertEquals("system" to "资深工程师", texts[0])
        assertEquals("system" to "遵循简洁输出规范", texts[1])
        assertTrue(texts[2].first == "system" && texts[2].second.contains("code-review"))
        assertEquals("user" to "上文", texts[3])
        assertEquals("assistant" to "收到", texts[4])
        assertEquals("user" to "修一下 bug", texts[5])
        assertEquals("system" to "知识库命中:修一下 bug", texts[6])
        assertEquals("system" to "本轮聚焦：修一下 bug", texts[7])
    }

    @Test
    fun `ST 预设模式下外部贡献者与作用域隔离生效且无预设记忆与技能不重复注入`() = runBlocking {
        val registry = TurnPipelineRegistry()
        registry.registerPromptContributor(ProjectSkillHistoryContributor())
        registry.registerPromptContributor(PresetlessSkillCatalogContributor(fakeSkills("only-presetless", "不应重复")))
        val runHandle = registry.registerPromptContributor(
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

        val assembler = ChatPromptAssembler(
            presetRepo = fakePresets(mapOf(BUILTIN_PRESET_ID to DefaultPresetFactory.createMinimal())),
            settingsRepo = fakeSettings(),
            modelRepo = fakeModels(),
            pipelineRegistry = registry,
        )
        val history = listOf(
            ChatMessage(
                id = "a1",
                role = ChatRole.Assistant,
                parts = listOf(ChatMessagePart.Tool(name = "skill", content = "${PROJECT_SKILL_RESULT_PREFIX}秘密正文", toolCallId = "tc1")),
            ),
        )
        val withRun = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Mio", avatar = "", modelId = "m1"),
            sessionConfig = SessionConfig(presetId = BUILTIN_PRESET_ID),
            modelWireId = "gpt",
            history = history,
            userInput = listOf(ChatMessagePart.Text("继续")),
            sessionId = "s1",
            runId = "run-1",
        )
        val allText = withRun.messages.joinToString("\n") { it.texts.joinToString("") }
        assertTrue(allText.contains("本次运行额外说明"))
        assertTrue(allText.contains("本次运行尾部提醒"))
        assertFalse(allText.contains("only-presetless"), "显式绑定预设且未声明 {{skill}} 时不得强塞技能目录")
        assertTrue(allText.contains("项目 Skill 正文只用于激活它的运行。"))
        assertFalse(allText.contains("秘密正文"))

        // 静态前缀在第一个非 system 消息之前
        val firstNonSystem = withRun.messages.indexOfFirst { it.role != "system" }
        val runPrefixIdx = withRun.messages.indexOfFirst { it.texts.any { t -> t.contains("本次运行额外说明") } }
        assertTrue(runPrefixIdx in 0 until firstNonSystem)

        // 解绑预设（presetId=""）即使装了 presetRepo 也走标准 Agent 钩子，自动注入技能目录
        val unbound = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Mio", avatar = "", modelId = "m1"),
            sessionConfig = SessionConfig(presetId = ""),
            modelWireId = "gpt",
            history = emptyList(),
            userInput = listOf(ChatMessagePart.Text("继续")),
            sessionId = "s1",
            runId = "run-1",
        )
        assertTrue(
            unbound.messages.any { m -> m.role == "system" && m.texts.any { it.contains("only-presetless") } },
            "未绑定预设时应走标准 Agent 钩子注入技能目录",
        )

        // 卸载/清作用域后立刻不再生效
        runHandle.unregister()
        val afterUnregister = assembler.assemble(
            assistant = Assistant(id = "a1", name = "Mio", avatar = "", modelId = "m1"),
            sessionConfig = SessionConfig(presetId = BUILTIN_PRESET_ID),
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
        val a = Assistant(id = "a1", name = "Mio", avatar = "", modelId = "m1")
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

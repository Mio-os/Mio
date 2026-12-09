package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.tools.local.FakeAssistantRepository
import com.mine.mio.core.tools.local.FakeModelRepository
import com.mine.mio.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// appconfig 5 工具契约（内容面）：元数据自省 / 常规权限档位 / 助手与预设、条目、正则读写及后端守卫透传。
class AppConfigToolsTest {

    @Test
    fun `appconfig 恰好暴露 5 个工具，读标 READ、写删标 CHANGE`() {
        val tools = allAppConfigTools(appConfigTestDeps())
        assertEquals(
            setOf("config_schema", "config_get", "config_create", "config_patch", "config_delete"),
            tools.map { it.definition.name }.toSet(),
        )
        assertEquals(ToolAccess.READ, tools.byName("config_schema").definition.access)
        assertEquals(ToolAccess.READ, tools.byName("config_get").definition.access)
        assertEquals(ToolAccess.CHANGE, tools.byName("config_create").definition.access)
        assertEquals(ToolAccess.CHANGE, tools.byName("config_patch").definition.access)
        assertEquals(ToolAccess.CHANGE, tools.byName("config_delete").definition.access)
    }

    @Test
    fun `config_schema 返回总目录与单域完整字段说明书`() = runTest {
        val schema = allAppConfigTools(appConfigTestDeps()).byName("config_schema")

        val catalog = schema.invoke(buildJsonObject {}, toolCall())
        assertTrue(!catalog.isError && "assistant" in catalog.text && "session_config" in catalog.text, catalog.text)
        assertTrue("安全边界" in catalog.text, catalog.text)

        val assistantSchema = schema.invoke(buildJsonObject { put("domain", "assistant") }, toolCall())
        assertTrue(!assistantSchema.isError && "workenv_id" in assistantSchema.text && "compress_precompact_percent" in assistantSchema.text, assistantSchema.text)
    }

    @Test
    fun `assistant patch 只改给定键并补全 workenv_id 与 compress_precompact_percent`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(
            Assistant(
                id = "a1", name = "旧名", avatar = "默", modelId = "m1",
                description = "旧描述", personality = "旧性格", background = "旧背景",
                localTools = listOf("workenv"), presetId = "p1", regexEnabled = false,
            ),
        )
        val patch = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("config_patch")

        val result = patch.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("id", "a1")
                put(
                    "fields",
                    buildJsonObject {
                        put("description", "新描述")
                        put("workenv_id", "w1")
                        put("compress_precompact_percent", 0)
                        put("regexEnabled", "驼峰不认")
                    },
                )
            },
            toolCall(),
        )

        val saved = assistants.assistantsNow().first { it.id == "a1" }
        assertEquals("新描述", saved.description)
        assertEquals("w1", saved.workenvId)
        assertEquals(0, saved.compressPrecompactPercent)
        assertEquals("旧性格", saved.personality, "未给字段不得被冲掉")
        assertEquals("旧背景", saved.background)
        assertEquals(listOf("workenv"), saved.localTools)
        assertTrue(result.text.startsWith("✅"), result.text)
        assertTrue("下一个请求" in result.text, result.text)
        assertTrue("仅影响之后新建的会话" in result.text, result.text)
        assertTrue("regexEnabled" in result.text, result.text)
    }

    @Test
    fun `assistant patch 空补丁与未知键返回可读错误与合法字段提示`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1"))
        val patch = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("config_patch")

        val empty = patch.invoke(buildJsonObject { put("domain", "assistant"); put("id", "a1") }, toolCall())
        assertTrue(empty.isError && "没有可应用的字段" in empty.text, empty.text)

        val badKey = patch.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("id", "a1")
                put("fields", buildJsonObject { put("badKey", "x") })
            },
            toolCall(),
        )
        assertTrue(badKey.isError && "合法字段" in badKey.text && "workenv_id" in badKey.text, badKey.text)
    }

    @Test
    fun `assistant create 落一行并回新 id 与模型回落`() = runTest {
        val assistants = FakeAssistantRepository()
        val models = FakeModelRepository()
        models.add(ModelInfo(id = "m1", wireId = "w", name = "W", providerId = "p1", providerName = "P", type = ModelType.CHAT))
        val sessions = FakeSessionRepository()
        sessions.add(ChatSession(id = "s1", title = "t", assistantId = "", modelId = "m1"))
        val create = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions, models = models))
            .byName("config_create")

        val r = create.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("fields", buildJsonObject { put("name", "新角色"); put("description", "描述") })
            },
            toolCall(),
        )

        assertTrue(r.text.startsWith("✅"), r.text)
        val created = assistants.assistantsNow().first { it.name == "新角色" }
        assertEquals("m1", created.modelId, "省略 model_id 时回落会话模型")
        assertEquals("描述", created.description)
        assertTrue(r.text.contains(created.id))
    }

    @Test
    fun `preset delete 把后端的不可删除原样回填给模型`() = runTest {
        val presets = FakePresetRepository()
        presets.builtinIds = setOf(BUILTIN_PRESET_ID)
        presets.byId[BUILTIN_PRESET_ID] = TavernPreset(id = BUILTIN_PRESET_ID, name = "默认预设")
        val delete = allAppConfigTools(appConfigTestDeps(presets = presets)).byName("config_delete")

        val r = delete.invoke(
            buildJsonObject { put("domain", "preset"); put("id", BUILTIN_PRESET_ID) },
            toolCall(),
        )

        assertTrue(r.isError && "内置预设不可删除" in r.text, r.text)
        assertTrue(presets.byId.containsKey(BUILTIN_PRESET_ID))
    }

    @Test
    fun `preset_entry 只改目标条目并保持结构槽位不可删不可改正文`() = runTest {
        val presets = FakePresetRepository()
        presets.byId["p1"] = TavernPreset(
            id = "p1",
            name = "P",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "main", name = "Main", marker = false),
                PresetEntry(entryIndex = 1, identifier = "chatHistory", name = "History", marker = true),
            ),
        )
        val tools = allAppConfigTools(appConfigTestDeps(presets = presets))
        val patch = tools.byName("config_patch")
        val delete = tools.byName("config_delete")

        val ok = patch.invoke(
            buildJsonObject {
                put("domain", "preset_entry")
                put("parent_id", "p1")
                put("id", "main")
                put("fields", buildJsonObject { put("content", "新正文") })
            },
            toolCall(),
        )
        assertTrue(ok.text.startsWith("✅"), ok.text)
        assertEquals("新正文", presets.byId["p1"]!!.entries.first { it.identifier == "main" }.content)

        val denied = delete.invoke(
            buildJsonObject { put("domain", "preset_entry"); put("parent_id", "p1"); put("id", "chatHistory") },
            toolCall(),
        )
        assertTrue(denied.isError && "结构性槽位" in denied.text, denied.text)
        assertEquals(2, presets.byId["p1"]!!.entries.size)
    }

    @Test
    fun `regex create 按归属派生 SCOPED 或 GLOBAL，并支持 tool_group 与 hook 只读索引`() = runTest {
        val regexes = FakeRegexRepository()
        val pipeline = TurnPipelineRegistry().apply {
            registerTurnHook(
                hook = object : TurnLifecycleHook { override val id = "audit" },
                scope = HookScope.OptIn(key = "p_audit:audit", pluginId = "p_audit"),
            )
        }
        val deps = AppConfigDeps(
            assistants = FakeAssistantRepository(),
            sessions = FakeSessionRepository(),
            presets = FakePresetRepository(),
            regexes = regexes,
            regexGroups = FakeRegexGroupRepository(),
            models = FakeModelRepository(),
            config = FakeConfigRepository(),
            deleteAssistant = {},
            cardImport = com.mine.mio.core.domain.assistant.AssistantCardImport(FakeAssistantRepository(), regexes),
            pipelineRegistry = { pipeline },
        )
        val tools = allAppConfigTools(deps)
        val create = tools.byName("config_create")
        val get = tools.byName("config_get")

        create.invoke(
            buildJsonObject {
                put("domain", "regex")
                put("fields", buildJsonObject { put("name", "私有"); put("find_regex", "a"); put("owner_assistant_id", "a1") })
            },
            toolCall(),
        )
        assertEquals(RegexScope.SCOPED, regexes.byId.values.single().scope)

        create.invoke(
            buildJsonObject {
                put("domain", "regex")
                put("fields", buildJsonObject { put("name", "全局"); put("find_regex", "b") })
            },
            toolCall(),
        )
        assertEquals(2, regexes.byId.size)
        assertTrue(regexes.byId.values.any { it.scope == RegexScope.GLOBAL })

        val groupsRes = get.invoke(buildJsonObject { put("domain", "tool_group") }, toolCall())
        assertTrue(!groupsRes.isError && "workenv" in groupsRes.text && "appconfig" in groupsRes.text, groupsRes.text)

        val hooksRes = get.invoke(buildJsonObject { put("domain", "hook") }, toolCall())
        assertTrue(!hooksRes.isError && "p_audit:audit" in hooksRes.text, hooksRes.text)
    }
}

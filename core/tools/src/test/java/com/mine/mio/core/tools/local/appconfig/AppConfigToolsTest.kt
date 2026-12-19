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
        assertTrue(!assistantSchema.isError && "description" in assistantSchema.text && "first_message" in assistantSchema.text, assistantSchema.text)
    }

    @Test
    fun `assistant patch 仅改给定合法角色卡键，夹带未知键直接拒收且不落库`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(
            Assistant(
                id = "a1", name = "旧名", avatar = "默",
                description = "旧描述", personality = "旧性格",
            ),
        )
        val patch = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("config_patch")

        // 反例：合法字段与未知字段混传必须整笔拦截、列出未知键和合法字段、且不得写入数据库
        val rejected = patch.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("id", "a1")
                put(
                    "fields",
                    buildJsonObject {
                        put("description", "脏写入")
                        put("regexEnabled", "驼峰不认")
                    },
                )
            },
            toolCall(),
        )
        assertTrue(rejected.isError, rejected.text)
        assertTrue("regexEnabled" in rejected.text && "合法字段" in rejected.text && "description" in rejected.text, rejected.text)
        assertEquals("旧描述", assistants.assistantsNow().first { it.id == "a1" }.description)

        // 正例：仅传合法字段时精确增量更新并保留未给字段
        val result = patch.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("id", "a1")
                put(
                    "fields",
                    buildJsonObject {
                        put("description", "新描述")
                        put("scenario", "新场景")
                    },
                )
            },
            toolCall(),
        )

        val saved = assistants.assistantsNow().first { it.id == "a1" }
        assertEquals("新描述", saved.description)
        assertEquals("新场景", saved.scenario)
        assertEquals("旧性格", saved.personality, "未给字段不得被冲掉")
        assertTrue(result.text.startsWith("✅"), result.text)
        assertTrue("下一个请求" in result.text, result.text)
    }

    @Test
    fun `assistant patch 空补丁与未知键返回可读错误与合法字段提示`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = ""))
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
        assertTrue(badKey.isError && "合法字段" in badKey.text && "description" in badKey.text, badKey.text)
    }

    @Test
    fun `assistant create 落一行并回新 id`() = runTest {
        val assistants = FakeAssistantRepository()
        val create = allAppConfigTools(appConfigTestDeps(assistants = assistants))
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

    @Test
    fun `BUG-0020 双核对齐：create 与 patch 严拒未知嵌套字段、非法 URL 与非法正则，放行合法边界`() = runTest {
        val fx = fullExtendedTestDeps()
        val tools = allAppConfigTools(fx.deps)
        val create = tools.byName("config_create")
        val patch = tools.byName("config_patch")

        // 1. assistant create 夹带幻觉字段必拒
        val badAstCreate = create.invoke(
            buildJsonObject {
                put("domain", "assistant")
                put("fields", buildJsonObject { put("name", "x"); put("hallucinatedField", 123) })
            },
            toolCall(),
        )
        assertTrue(badAstCreate.isError && "hallucinatedField" in badAstCreate.text && "合法字段" in badAstCreate.text, badAstCreate.text)

        // 2. provider create/patch 拒收非法 base_url（not-a-url / javascript:alert(1)），放行合法 URL
        for (badUrl in listOf("not-a-url", "javascript:alert(1)")) {
            val badProv = create.invoke(
                buildJsonObject {
                    put("domain", "provider")
                    put("fields", buildJsonObject { put("name", "BadP"); put("type", "OpenAI"); put("base_url", badUrl) })
                },
                toolCall(),
            )
            assertTrue(badProv.isError && "Base URL" in badProv.text, "expected url error for $badUrl: ${badProv.text}")
        }
        assertTrue(fx.providers.byId.isEmpty())

        val okProv = create.invoke(
            buildJsonObject {
                put("domain", "provider")
                put("fields", buildJsonObject { put("name", "GoodP"); put("type", "OpenAI"); put("base_url", "https://example.com/v1") })
            },
            toolCall(),
        )
        assertTrue(!okProv.isError && okProv.text.startsWith("✅"), okProv.text)
        val pid = fx.providers.byId.keys.single()

        val badProvPatch = patch.invoke(
            buildJsonObject {
                put("domain", "provider")
                put("id", pid)
                put("fields", buildJsonObject { put("base_url", "not-a-url") })
            },
            toolCall(),
        )
        assertTrue(badProvPatch.isError && "Base URL" in badProvPatch.text, badProvPatch.text)
        assertEquals("https://example.com/v1", fx.providers.byId[pid]!!.baseUrl)

        // 2b. provider protocol_config 严格校验：未知键/非法 JSON 必拒，合法方言补丁落库
        val badDialectPatch = patch.invoke(
            buildJsonObject {
                put("domain", "provider")
                put("id", pid)
                put("fields", buildJsonObject { put("protocol_config", """{"unknownField":1}""") })
            },
            toolCall(),
        )
        assertTrue(badDialectPatch.isError, badDialectPatch.text)
        assertEquals("", fx.providers.byId[pid]!!.protocolConfig)

        val okDialectPatch = patch.invoke(
            buildJsonObject {
                put("domain", "provider")
                put("id", pid)
                put("fields", buildJsonObject { put("protocol_config", """{"presetId":"openai_chat_modern"}""") })
            },
            toolCall(),
        )
        assertTrue(!okDialectPatch.isError && okDialectPatch.text.startsWith("✅"), okDialectPatch.text)
        assertEquals("""{"presetId":"openai_chat_modern"}""", fx.providers.byId[pid]!!.protocolConfig)

        // 2c. model capability_config.dialect 严格校验：未知键必拒，合法方言补丁落库
        val badModelCap = create.invoke(
            buildJsonObject {
                put("domain", "model")
                put(
                    "fields",
                    buildJsonObject {
                        put("provider_id", pid)
                        put("wire_id", "gpt-5-bad-dialect")
                        put("capability_config", """{"dialect":{"unknownField":1}}""")
                    },
                )
            },
            toolCall(),
        )
        assertTrue(badModelCap.isError, badModelCap.text)

        val okModelCap = create.invoke(
            buildJsonObject {
                put("domain", "model")
                put(
                    "fields",
                    buildJsonObject {
                        put("provider_id", pid)
                        put("wire_id", "gpt-5-ok-dialect")
                        put("capability_config", """{"nativeWebSearch":true,"dialect":{"fallbackMaxTokens":4096}}""")
                    },
                )
            },
            toolCall(),
        )
        assertTrue(!okModelCap.isError && okModelCap.text.startsWith("✅"), okModelCap.text)

        // 3. regex create/patch 拒收非法正则 [unclosed 与未知标志 /foo/z，放行合法正则 foo\d+
        for (badRx in listOf("[unclosed", "/foo/z")) {
            val res = create.invoke(
                buildJsonObject {
                    put("domain", "regex")
                    put("fields", buildJsonObject { put("name", "BadRx"); put("find_regex", badRx) })
                },
                toolCall(),
            )
            assertTrue(res.isError, "expected regex error for $badRx: ${res.text}")
        }
        val okRx = create.invoke(
            buildJsonObject {
                put("domain", "regex")
                put("fields", buildJsonObject { put("name", "GoodRx"); put("find_regex", "foo\\d+") })
            },
            toolCall(),
        )
        assertTrue(!okRx.isError && okRx.text.startsWith("✅"), okRx.text)
        val rxId = (fx.deps.regexes as FakeRegexRepository).byId.keys.single()
        val badRxPatch = patch.invoke(
            buildJsonObject {
                put("domain", "regex")
                put("id", rxId)
                put("fields", buildJsonObject { put("find_regex", "[unclosed") })
            },
            toolCall(),
        )
        assertTrue(badRxPatch.isError, badRxPatch.text)

        // 4. 同类横扫：mcp_server.url 与 voice_profile.base_url 同样拒收非法 URL
        val badMcp = create.invoke(
            buildJsonObject {
                put("domain", "mcp_server")
                put("fields", buildJsonObject { put("name", "BadMcp"); put("url", "not-a-url") })
            },
            toolCall(),
        )
        assertTrue(badMcp.isError && "MCP 服务 URL" in badMcp.text, badMcp.text)

        val badVoice = create.invoke(
            buildJsonObject {
                put("domain", "voice_profile")
                put("fields", buildJsonObject { put("name", "BadVoice"); put("base_url", "javascript:alert(1)") })
            },
            toolCall(),
        )
        assertTrue(badVoice.isError && "Base URL" in badVoice.text, badVoice.text)
    }
}

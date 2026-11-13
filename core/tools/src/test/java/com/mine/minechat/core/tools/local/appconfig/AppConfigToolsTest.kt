package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.ModelInfo
import com.mine.minechat.core.model.ModelType
import com.mine.minechat.core.model.PresetEntry
import com.mine.minechat.core.model.RegexScope
import com.mine.minechat.core.model.RunSource
import com.mine.minechat.core.model.TavernPreset
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.WorldBook
import com.mine.minechat.core.tools.local.FakeAssistantRepository
import com.mine.minechat.core.tools.local.FakeModelRepository
import com.mine.minechat.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// appconfig 工具契约：写口直连仓库（RMW 只改给定键）、后端守卫原样回填、归属派生与 UI 同口径。
class AppConfigToolsTest {

    private fun deps(
        assistants: FakeAssistantRepository = FakeAssistantRepository(),
        sessions: FakeSessionRepository = FakeSessionRepository(),
        presets: FakePresetRepository = FakePresetRepository(),
        books: FakeWorldBookRepository = FakeWorldBookRepository(),
        regexes: FakeRegexRepository = FakeRegexRepository(),
        groups: FakeRegexGroupRepository = FakeRegexGroupRepository(),
        models: FakeModelRepository = FakeModelRepository(),
    ) = AppConfigDeps(assistants, sessions, presets, books, regexes, groups, models, null)

    private fun call(sessionId: String = "s1") = ToolCallContext(
        tool = dummyTool(),
        name = "x",
        arguments = buildJsonObject {},
        sessionId = sessionId,
        replyId = "r1",
        runSource = RunSource.USER,
        rootSessionId = sessionId,
    )

    // 只满足 ToolCallContext.tool 的非空字段（工具体不读它）
    private fun dummyTool() = object : Tool {
        override val definition = ToolDefinition(
            name = "dummy",
            description = "",
            inputSchema = buildJsonObject {},
            source = ToolSource.LOCAL,
        )

        override suspend fun invoke(arguments: JsonObject, call: ToolCallContext) = ToolResultContent("")
    }

    private fun tools(d: AppConfigDeps) = assistantConfigTools(d) + presetConfigTools(d) + worldBookConfigTools(d) + regexConfigTools(d)

    // ---- assistant_update：RMW 只改给定键 ----
    @Test
    fun `assistant_update 只改给定键，其余字段原样保留`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(
            Assistant(
                id = "a1", name = "旧名", avatar = "默", modelId = "m1",
                description = "旧描述", personality = "旧性格", background = "旧背景",
                localTools = listOf("workenv"), presetId = "p1", regexEnabled = false,
            ),
        )
        val d = deps(assistants = assistants)
        val tool = tools(d).first { it.definition.name == "assistant_update" }

        val result = tool.invoke(
            buildJsonObject {
                put("assistant_id", "a1")
                put("description", "新描述")
                put("regexEnabled", "驼峰不认")
            },
            call(),
        )

        val saved = assistants.assistantsNow().first { it.id == "a1" }
        assertEquals("新描述", saved.description, "给定键必须写入")
        assertEquals("旧性格", saved.personality, "未给字段不得被冲掉")
        assertEquals("旧背景", saved.background)
        assertEquals(listOf("workenv"), saved.localTools)
        assertEquals("p1", saved.presetId)
        assertEquals(false, saved.regexEnabled)
        assertTrue(result.text.startsWith("✅"), "应当成功回执：${result.text}")
        assertTrue("下一个请求" in result.text, "卡字段回执须说明下一个请求生效")
        assertTrue("regexEnabled" in result.text, "驼峰键须被点名为不认识：${result.text}")
    }

    @Test
    fun `assistant_update 空补丁报可读错误`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1"))
        val d = deps(assistants = assistants)
        val tool = tools(d).first { it.definition.name == "assistant_update" }

        val empty = tool.invoke(buildJsonObject { put("assistant_id", "a1") }, call())
        assertTrue(empty.isError, "空补丁不应静默成功")
        assertTrue("没有可应用的字段" in empty.text, empty.text)
    }

    @Test
    fun `assistant_update 会话快照类字段回执写明只影响新会话`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1"))
        val d = deps(assistants = assistants)
        val tool = tools(d).first { it.definition.name == "assistant_update" }

        val r = tool.invoke(
            buildJsonObject {
                put("assistant_id", "a1")
                put("world_book_enabled", false)
                put("description", "d")
            },
            call(),
        )
        assertTrue("仅影响之后新建的会话" in r.text, "绑定类须如实分档：${r.text}")
        assertTrue("world_book_enabled" in r.text)
    }

    // ---- assistant_create ----
    @Test
    fun `assistant_create 落一行并回新 id 与模型回落`() = runTest {
        val assistants = FakeAssistantRepository()
        val models = FakeModelRepository()
        models.add(ModelInfo(id = "m1", wireId = "w", name = "W", providerId = "p1", providerName = "P", type = ModelType.CHAT))
        val sessions = FakeSessionRepository()
        sessions.add(ChatSession(id = "s1", title = "t", assistantId = "", modelId = "m1"))
        val d = deps(assistants = assistants, sessions = sessions, models = models)
        val tool = tools(d).first { it.definition.name == "assistant_create" }

        val r = tool.invoke(
            buildJsonObject {
                put("name", "新角色")
                put("description", "描述")
            },
            call(),
        )

        assertTrue(r.text.startsWith("✅"), r.text)
        val created = assistants.assistantsNow().first { it.name == "新角色" }
        assertEquals("m1", created.modelId, "省略 model_id 时回落会话模型")
        assertEquals("描述", created.description)
        assertTrue(r.text.contains(created.id), "回执须带新 id")
    }

    // ---- 后端守卫：内置预设删除原样回填 ----
    @Test
    fun `preset_delete 把后端的不可删除原样回填给模型`() = runTest {
        val presets = FakePresetRepository()
        presets.builtinIds = setOf(BUILTIN_PRESET_ID)
        presets.byId[BUILTIN_PRESET_ID] = TavernPreset(id = BUILTIN_PRESET_ID, name = "默认预设")
        val d = deps(presets = presets)
        val tool = tools(d).first { it.definition.name == "preset_delete" }

        val r = tool.invoke(buildJsonObject { put("preset_id", BUILTIN_PRESET_ID) }, call())

        assertTrue(r.isError, "内置预设必须删不掉")
        assertTrue("内置预设不可删除" in r.text, "须回后端同一句人话：${r.text}")
        assertTrue(presets.byId.containsKey(BUILTIN_PRESET_ID), "库里那条必须还在")
    }

    // ---- 预设条目：只动指定条目 ----
    @Test
    fun `preset_entry_update 只改目标条目并保持结构槽位不可删`() = runTest {
        val presets = FakePresetRepository()
        presets.byId["p1"] = TavernPreset(
            id = "p1",
            name = "P",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "main", name = "Main", marker = false),
                PresetEntry(entryIndex = 1, identifier = "chatHistory", name = "History", marker = true),
            ),
        )
        val d = deps(presets = presets)
        val tool = tools(d).first { it.definition.name == "preset_entry_update" }

        val ok = tool.invoke(
            buildJsonObject {
                put("preset_id", "p1")
                put("identifier", "main")
                put("op", "update")
                put("content", "新正文")
            },
            call(),
        )
        assertTrue(ok.text.startsWith("✅"), ok.text)
        assertEquals("新正文", presets.byId["p1"]!!.entries.first { it.identifier == "main" }.content)
        assertEquals("History", presets.byId["p1"]!!.entries.first { it.identifier == "chatHistory" }.name, "其它条目不得被动")

        val denied = tool.invoke(
            buildJsonObject { put("preset_id", "p1"); put("identifier", "chatHistory"); put("op", "delete") },
            call(),
        )
        assertTrue(denied.isError && "结构性槽位" in denied.text, "marker 槽不可删：${denied.text}")
        assertEquals(2, presets.byId["p1"]!!.entries.size)
    }

    // ---- 世界书：条目级 RMW ----
    @Test
    fun `worldbook_entry_upsert 新建与更新都不动其它条目`() = runTest {
        val books = FakeWorldBookRepository()
        books.byId["b1"] = WorldBook(id = "b1", name = "书", entries = listOf(entry("e1", "旧条目", "旧正文")))
        val d = deps(books = books)
        val tool = tools(d).first { it.definition.name == "worldbook_entry_upsert" }

        tool.invoke(
            buildJsonObject { put("book_id", "b1"); put("entry_id", "e1"); put("content", "新正文") },
            call(),
        )
        assertEquals(1, books.byId["b1"]!!.entries.size, "更新不得新增条目")
        assertEquals("新正文", books.byId["b1"]!!.entries.single().content)
        assertEquals("旧条目", books.byId["b1"]!!.entries.single().title, "未给字段保留")

        tool.invoke(
            buildJsonObject { put("book_id", "b1"); put("title", "加一条"); put("content", "c") },
            call(),
        )
        assertEquals(2, books.byId["b1"]!!.entries.size)
    }

    @Test
    fun `worldbook_delete 拒绝删除助手私有书`() = runTest {
        val books = FakeWorldBookRepository()
        books.byId["priv"] = WorldBook(id = "priv", name = "私有", ownerAssistantId = "a1")
        val d = deps(books = books)
        val tool = tools(d).first { it.definition.name == "worldbook_delete" }

        val r = tool.invoke(buildJsonObject { put("book_id", "priv") }, call())
        assertTrue(r.isError && "私有世界书" in r.text, "与 UI 口径一致（无独立删除入口）：${r.text}")
        assertTrue(books.byId.containsKey("priv"))
    }

    // ---- 正则：scope 由归属派生 ----
    @Test
    fun `regex_upsert 助手私有派生 SCOPED，全局派生 GLOBAL`() = runTest {
        val regexes = FakeRegexRepository()
        val d = deps(regexes = regexes)
        val tool = tools(d).first { it.definition.name == "regex_upsert" }

        tool.invoke(
            buildJsonObject {
                put("name", "私有脚本")
                put("find_regex", "a")
                put("owner_assistant_id", "a1")
            },
            call(),
        )
        assertEquals(RegexScope.SCOPED, regexes.byId.values.single().scope)

        tool.invoke(
            buildJsonObject { put("name", "全局脚本"); put("find_regex", "b") },
            call(),
        )
        assertEquals(2, regexes.byId.size)
        assertTrue(regexes.byId.values.any { it.scope == RegexScope.GLOBAL })
    }

    // ---- 补丁纯函数：数组语义 ----
    @Test
    fun `补丁空数组=清空，非字符串元素被忽略`() {
        val base = Assistant(
            id = "a", name = "n", avatar = "", modelId = "m",
            alternateGreetings = listOf("g1", "g2"), referencedWorldBookIds = listOf("b1"),
        )
        val (patched, changed) = AssistantPatch.apply(
            base,
            buildJsonObject {
                put("alternate_greetings", buildJsonArray { })
                put("referenced_worldbook_ids", kotlinx.serialization.json.buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive(1))
                    add(kotlinx.serialization.json.JsonPrimitive("b2"))
                })
            },
        )
        assertTrue(patched.alternateGreetings.isEmpty(), "空数组 = 显式清空")
        assertEquals(listOf("b2"), patched.referencedWorldBookIds, "非字符串元素忽略，不得抛")
        assertEquals(setOf("alternate_greetings", "referenced_worldbook_ids"), changed.toSet())
    }
}
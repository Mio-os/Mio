package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.BUILTIN_PRESET_ID
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.ModelInfo
import com.mine.mio.core.model.ModelType
import com.mine.mio.core.model.PresetEntry
import com.mine.mio.core.model.RegexScope
import com.mine.mio.core.model.TavernPreset
import com.mine.mio.core.model.WorldBook
import com.mine.mio.core.tools.local.FakeAssistantRepository
import com.mine.mio.core.tools.local.FakeModelRepository
import com.mine.mio.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// appconfig 工具契约（内容面）：写口直连仓库（RMW 只改给定键）、后端守卫原样回填、归属派生与 UI 同口径。
class AppConfigToolsTest {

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
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("assistant_update")

        val result = tool.invoke(
            buildJsonObject {
                put("assistant_id", "a1")
                put("description", "新描述")
                put("regexEnabled", "驼峰不认")
            },
            toolCall(),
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
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("assistant_update")

        val empty = tool.invoke(buildJsonObject { put("assistant_id", "a1") }, toolCall())
        assertTrue(empty.isError, "空补丁不应静默成功")
        assertTrue("没有可应用的字段" in empty.text, empty.text)
    }

    @Test
    fun `assistant_update 会话快照类字段回执写明只影响新会话`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1"))
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("assistant_update")

        val r = tool.invoke(
            buildJsonObject {
                put("assistant_id", "a1")
                put("world_book_enabled", false)
                put("description", "d")
            },
            toolCall(),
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
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions, models = models))
            .byName("assistant_create")

        val r = tool.invoke(buildJsonObject { put("name", "新角色"); put("description", "描述") }, toolCall())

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
        val tool = allAppConfigTools(appConfigTestDeps(presets = presets)).byName("preset_delete")

        val r = tool.invoke(buildJsonObject { put("preset_id", BUILTIN_PRESET_ID) }, toolCall())

        assertTrue(r.isError, "内置预设必须删不掉")
        assertTrue("内置预设不可删除" in r.text, "须回后端同一句人话：${r.text}")
        assertTrue(presets.byId.containsKey(BUILTIN_PRESET_ID), "库里那条必须还在")
    }

    // ---- 预设条目：只动指定条目 ----
    @Test
    fun `preset_entry_update 默认只改目标条目并保持结构槽位不可删`() = runTest {
        val presets = FakePresetRepository()
        presets.byId["p1"] = TavernPreset(
            id = "p1",
            name = "P",
            entries = listOf(
                PresetEntry(entryIndex = 0, identifier = "main", name = "Main", marker = false),
                PresetEntry(entryIndex = 1, identifier = "chatHistory", name = "History", marker = true),
            ),
        )
        val tool = allAppConfigTools(appConfigTestDeps(presets = presets)).byName("preset_entry_update")
        assertTrue(tool.definition.inputSchema.getValue("required").jsonArray.none { it.jsonPrimitive.content == "op" })

        val ok = tool.invoke(
            buildJsonObject {
                put("preset_id", "p1")
                put("identifier", "main")
                put("content", "新正文")
            },
            toolCall(),
        )
        assertTrue(ok.text.startsWith("✅"), ok.text)
        assertEquals("新正文", presets.byId["p1"]!!.entries.first { it.identifier == "main" }.content)
        assertEquals("History", presets.byId["p1"]!!.entries.first { it.identifier == "chatHistory" }.name, "其它条目不得被动")

        val denied = tool.invoke(
            buildJsonObject { put("preset_id", "p1"); put("identifier", "chatHistory"); put("op", "delete") },
            toolCall(),
        )
        assertTrue(denied.isError && "结构性槽位" in denied.text, "marker 槽不可删：${denied.text}")
        assertEquals(2, presets.byId["p1"]!!.entries.size)
    }

    // ---- 世界书：条目级 RMW ----
    @Test
    fun `worldbook_entry_upsert 新建与更新都不动其它条目`() = runTest {
        val books = FakeWorldBookRepository()
        books.byId["b1"] = WorldBook(id = "b1", name = "书", entries = listOf(entry("e1", "旧条目", "旧正文")))
        val tool = allAppConfigTools(appConfigTestDeps(books = books)).byName("worldbook_entry_upsert")

        tool.invoke(buildJsonObject { put("book_id", "b1"); put("entry_id", "e1"); put("content", "新正文") }, toolCall())
        assertEquals(1, books.byId["b1"]!!.entries.size, "更新不得新增条目")
        assertEquals("新正文", books.byId["b1"]!!.entries.single().content)
        assertEquals("旧条目", books.byId["b1"]!!.entries.single().title, "未给字段保留")

        tool.invoke(buildJsonObject { put("book_id", "b1"); put("title", "加一条"); put("content", "c") }, toolCall())
        assertEquals(2, books.byId["b1"]!!.entries.size)
    }

    @Test
    fun `worldbook_delete 拒绝删除助手私有书`() = runTest {
        val books = FakeWorldBookRepository()
        books.byId["priv"] = WorldBook(id = "priv", name = "私有", ownerAssistantId = "a1")
        val tool = allAppConfigTools(appConfigTestDeps(books = books)).byName("worldbook_delete")

        val r = tool.invoke(buildJsonObject { put("book_id", "priv") }, toolCall())
        assertTrue(r.isError && "私有世界书" in r.text, "与 UI 口径一致（无独立删除入口）：${r.text}")
        assertTrue(books.byId.containsKey("priv"))
    }

    // ---- 正则：scope 由归属派生 ----
    @Test
    fun `regex_upsert 助手私有派生 SCOPED，全局派生 GLOBAL`() = runTest {
        val regexes = FakeRegexRepository()
        val tool = allAppConfigTools(appConfigTestDeps(regexes = regexes)).byName("regex_upsert")

        tool.invoke(
            buildJsonObject { put("name", "私有脚本"); put("find_regex", "a"); put("owner_assistant_id", "a1") },
            toolCall(),
        )
        assertEquals(RegexScope.SCOPED, regexes.byId.values.single().scope)

        tool.invoke(buildJsonObject { put("name", "全局脚本"); put("find_regex", "b") }, toolCall())
        assertEquals(2, regexes.byId.size)
        assertTrue(regexes.byId.values.any { it.scope == RegexScope.GLOBAL })
    }
}

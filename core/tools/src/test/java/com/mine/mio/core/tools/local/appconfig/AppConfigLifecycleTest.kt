package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.ChatSession
import com.mine.mio.core.model.SessionConfig
import com.mine.mio.core.tools.local.FakeAssistantRepository
import com.mine.mio.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// appconfig 工具契约（生命周期 + 配置层）：读写全局/会话配置、删除影响面、卡导入与补丁数组语义。
class AppConfigLifecycleTest {

    @Test
    fun `session_config 支持读现值、拒写死引用且不落半截、写入新增记忆与工作区字段`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1", presetId = "p1"))
        val sessions = FakeSessionRepository()
        sessions.add(
            ChatSession(
                id = "s1", title = "编程会话", assistantId = "a1", modelId = "m1",
                config = SessionConfig(presetId = "p1", regexEnabled = true),
            ),
        )
        val tools = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions))
        val get = tools.byName("config_get")
        val patch = tools.byName("config_patch")

        val read = get.invoke(buildJsonObject { put("domain", "session_config") }, toolCall())
        assertTrue(!read.isError && "编程会话" in read.text && "memory: auto_extract=false" in read.text, read.text)

        val bad = patch.invoke(
            buildJsonObject {
                put("domain", "session_config")
                put(
                    "fields",
                    buildJsonObject {
                        put("regex_enabled", false)
                        put("regex_group_ids", buildJsonArray { add(JsonPrimitive("g9")) })
                    },
                )
            },
            toolCall(),
        )
        assertTrue(bad.isError && "正则组不可用" in bad.text, bad.text)
        assertEquals(true, sessions.getById("s1")!!.config!!.regexEnabled, "校验失败必须整笔不落库")

        val ok = patch.invoke(
            buildJsonObject {
                put("domain", "session_config")
                put(
                    "fields",
                    buildJsonObject {
                        put("regex_enabled", false)
                        put("workenv_id", "w1")
                        put("workspace_context", true)
                        put("workspace_cwd", "/repo")
                        put("compress_precompact_percent", 0)
                        put("memory_auto_extract", true)
                    },
                )
            },
            toolCall(),
        )
        assertTrue(ok.text.startsWith("✅"), ok.text)
        val cfg = sessions.getById("s1")!!.config!!
        assertEquals(false, cfg.regexEnabled)
        assertEquals("w1", cfg.workenvId)
        assertEquals(true, cfg.workspaceContext)
        assertEquals("/repo", cfg.workspaceCwd)
        assertEquals(0, cfg.compressPrecompactPercent)
        assertEquals(true, cfg.memoryAutoExtract)
        assertEquals("p1", cfg.presetId, "未给键必须保留")
        assertTrue("下一个请求" in ok.text)
    }

    @Test
    fun `global_config 支持读现值与修改默认配置`() = runTest {
        val config = FakeConfigRepository()
        val tools = allAppConfigTools(appConfigTestDeps(config = config))
        val get = tools.byName("config_get")
        val patch = tools.byName("config_patch")

        val r = patch.invoke(
            buildJsonObject {
                put("domain", "global_config")
                put(
                    "fields",
                    buildJsonObject {
                        put("regex_enabled", false)
                        put("memory_auto_extract", true)
                        put("local_tools", buildJsonArray { })
                    },
                )
            },
            toolCall(),
        )
        assertTrue(r.text.startsWith("✅") && "已有会话保持自身配置" in r.text, r.text)
        assertEquals(false, config.seed.regexEnabled)
        assertEquals(true, config.seed.memoryAutoExtract)
        assertTrue(config.seed.localTools.isEmpty())

        val read = get.invoke(buildJsonObject { put("domain", "global_config") }, toolCall())
        assertTrue(!read.isError && "auto_extract=true" in read.text, read.text)
    }

    @Test
    fun `assistant delete 走删除端口并回报会话影响面`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a2", name = "要被删的", avatar = "", modelId = "m1"))
        val sessions = FakeSessionRepository()
        sessions.add(ChatSession(id = "s1", title = "1", assistantId = "a2"))
        sessions.add(ChatSession(id = "s2", title = "2", assistantId = "a2"))
        val deleted = mutableListOf<String>()
        val delete = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions, deleted = deleted))
            .byName("config_delete")

        val r = delete.invoke(buildJsonObject { put("domain", "assistant"); put("id", "a2") }, toolCall())

        assertTrue(r.text.startsWith("✅"), r.text)
        assertEquals(listOf("a2"), deleted)
        assertTrue("2 个会话" in r.text && "级联影响" in r.text, r.text)
        assertTrue("记忆" in impactText(0))
    }

    @Test
    fun `assistant create 通过 from_card_json 直接吃卡 JSON 建助手`() = runTest {
        val assistants = FakeAssistantRepository()
        val create = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("config_create")

        val card = """
            {"spec":"chara_card_v2","spec_version":"2.0","data":{
              "name":"卡角色","description":"卡描述","personality":"冷静","scenario":"雨夜",
              "first_mes":"你来了","mes_example":"<START>","creator_notes":"","extensions":{}
            }}
        """.trimIndent()

        val r = create.invoke(
            buildJsonObject { put("domain", "assistant"); put("from_card_json", card) },
            toolCall(),
        )

        assertTrue(r.text.startsWith("✅"), r.text)
        val created = assistants.assistantsNow().first { it.name == "卡角色" }
        assertEquals("卡描述", created.description)
        assertEquals("雨夜", created.scenario)
        assertEquals("你来了", created.firstMessage)
    }

    @Test
    fun `补丁空数组=清空，非字符串元素被忽略`() {
        val base = Assistant(
            id = "a", name = "n", avatar = "", modelId = "m",
            alternateGreetings = listOf("g1", "g2"), regexGroupIds = listOf("g1"),
        )
        val (patched, changed) = AssistantPatch.apply(
            base,
            buildJsonObject {
                put("alternate_greetings", buildJsonArray { })
                put(
                    "regex_group_ids",
                    buildJsonArray {
                        add(JsonPrimitive(1))
                        add(JsonPrimitive("g2"))
                    },
                )
            },
        )
        assertTrue(patched.alternateGreetings.isEmpty())
        assertEquals(listOf("g2"), patched.regexGroupIds)
        assertEquals(setOf("alternate_greetings", "regex_group_ids"), changed.toSet())
    }
}

package com.mine.minechat.core.tools.local.appconfig

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.ChatSession
import com.mine.minechat.core.model.SessionConfig
import com.mine.minechat.core.tools.local.FakeAssistantRepository
import com.mine.minechat.core.tools.local.FakeSessionRepository
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// appconfig 工具契约（生命周面 + 配置层）：删除影响面 / 卡导入 / 会话快照 / 全局种子 / 补丁数组语义。
class AppConfigLifecycleTest {

    // ---- 会话快照：唯一能「让绑定改动当轮生效」的口 ----
    @Test
    fun `session_config_update 拒写死引用且不落半截`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a1", name = "n", avatar = "", modelId = "m1", presetId = "p1"))
        val sessions = FakeSessionRepository()
        sessions.add(
            ChatSession(
                id = "s1", title = "t", assistantId = "a1", modelId = "m1",
                config = SessionConfig(presetId = "p1", regexEnabled = true),
            ),
        )
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions))
            .byName("session_config_update")

        val bad = tool.invoke(
            buildJsonObject {
                put("regex_enabled", false)
                put("referenced_worldbook_ids", buildJsonArray { add(JsonPrimitive("b9")) })
            },
            toolCall(),
        )
        assertTrue(bad.isError && "世界书不存在" in bad.text, "引用不存在必须拒写：${bad.text}")
        assertEquals(true, sessions.getById("s1")!!.config!!.regexEnabled, "校验失败必须整笔不落库")

        val ok = tool.invoke(buildJsonObject { put("regex_enabled", false) }, toolCall())
        assertTrue(ok.text.startsWith("✅"), ok.text)
        val cfg = sessions.getById("s1")!!.config!!
        assertEquals(false, cfg.regexEnabled)
        assertEquals("p1", cfg.presetId, "未给键必须保留")
        assertTrue("下一个请求" in ok.text, "会话快照必须回「下一个请求起生效」")
    }

    // ---- 全局种子：只影响之后新建的助手 ----
    @Test
    fun `global_config_update 写种子且回执写明不回溯`() = runTest {
        val config = FakeConfigRepository()
        val tool = allAppConfigTools(appConfigTestDeps(config = config)).byName("global_config_update")

        val r = tool.invoke(
            buildJsonObject { put("world_book_enabled", false); put("local_tools", buildJsonArray { }) },
            toolCall(),
        )

        assertTrue(r.text.startsWith("✅"), r.text)
        assertEquals(false, config.seed.worldBookEnabled)
        assertTrue(config.seed.localTools.isEmpty())
        assertTrue("仅影响之后新建的助手" in r.text, r.text)
    }

    // ---- 删除：走与 UI 同一个用例（端口）且回报级联面 ----
    @Test
    fun `assistant_delete 走删除端口并回报会话影响面`() = runTest {
        val assistants = FakeAssistantRepository()
        assistants.add(Assistant(id = "a2", name = "要被删的", avatar = "", modelId = "m1"))
        val sessions = FakeSessionRepository()
        sessions.add(ChatSession(id = "s1", title = "1", assistantId = "a2"))
        sessions.add(ChatSession(id = "s2", title = "2", assistantId = "a2"))
        val deleted = mutableListOf<String>()
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants, sessions = sessions, deleted = deleted))
            .byName("assistant_delete")

        val r = tool.invoke(buildJsonObject { put("assistant_id", "a2") }, toolCall())

        assertTrue(r.text.startsWith("✅"), r.text)
        assertEquals(listOf("a2"), deleted, "必须走与 UI 同一个删除用例（此处为端口）")
        assertTrue("2 个会话" in r.text, "影响面必须如实：${r.text}")
        assertTrue("级联影响" in r.text, r.text)
        assertTrue("记忆" in impactText(0), "级联文案须点明记忆/定时/待办")
    }

    // ---- 卡导入：直接吃 JSON 文本，不落中间文件 ----
    @Test
    fun `assistant_card_import 直接吃卡 JSON 建助手`() = runTest {
        val assistants = FakeAssistantRepository()
        val tool = allAppConfigTools(appConfigTestDeps(assistants = assistants)).byName("assistant_card_import")

        val card = """
            {"spec":"chara_card_v2","spec_version":"2.0","data":{
              "name":"卡角色","description":"卡描述","personality":"冷静","scenario":"雨夜",
              "first_mes":"你来了","mes_example":"<START>","creator_notes":"","extensions":{}
            }}
        """.trimIndent()

        val r = tool.invoke(buildJsonObject { put("card_json", card) }, toolCall())

        assertTrue(r.text.startsWith("✅"), "卡导入应成功：${r.text}")
        val created = assistants.assistantsNow().first { it.name == "卡角色" }
        assertEquals("卡描述", created.description)
        assertEquals("雨夜", created.scenario)
        assertEquals("你来了", created.firstMessage)
    }

    // ---- 补丁纯函数：数组语义（空数组 = 清空，数字元素丢弃） ----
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
                put(
                    "referenced_worldbook_ids",
                    buildJsonArray {
                        add(JsonPrimitive(1))
                        add(JsonPrimitive("b2"))
                    },
                )
            },
        )
        assertTrue(patched.alternateGreetings.isEmpty(), "空数组 = 显式清空")
        assertEquals(listOf("b2"), patched.referencedWorldBookIds, "非字符串元素忽略，不得抛")
        assertEquals(setOf("alternate_greetings", "referenced_worldbook_ids"), changed.toSet())
    }
}
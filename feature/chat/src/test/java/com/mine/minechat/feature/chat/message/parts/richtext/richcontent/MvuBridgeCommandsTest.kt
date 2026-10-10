package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import com.mine.minechat.core.domain.repository.MessageVariableRepository
import com.mine.minechat.core.model.MessageVariable
import com.mine.minechat.core.model.VariableUpdateStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T12 MVU 变量命令集：真 [com.mine.minechat.core.domain.variable.VariableEngine] + 假仓——
 * JSR 六命令语义、D5 写目标钉楼层、rawUpdate 追加可重演、scope 裁定（message 疗程）逐条收口。
 */
class MvuBridgeCommandsTest {

    /** 假仓：显式 parent 链（nearestWithData = 含自身沿链向上首个有数据行——D5 语义）。 */
    private class FakeRepo : MessageVariableRepository {
        val rows = mutableMapOf<String, MessageVariable>()
        val parentOf = mutableMapOf<String, String>()

        override suspend fun ofMessage(messageId: String): MessageVariable? = rows[messageId]

        override suspend fun nearestWithData(messageId: String): MessageVariable? {
            var cursor: String? = messageId
            while (cursor != null) {
                rows[cursor]?.takeIf { it.hasData }?.let { return it }
                cursor = parentOf[cursor]
            }
            return null
        }

        override suspend fun bySession(sessionId: String): List<MessageVariable> = emptyList()

        override suspend fun upsert(variable: MessageVariable) {
            rows[variable.messageId] = variable
        }
    }

    private fun commands(repo: FakeRepo, context: RichBridgeContext?) =
        RichBridgeDispatcher().also { MvuBridgeCommands(repo) { context }.registerInto(it) }

    private fun args(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun resultTree(json: String) = Json.parseToJsonElement(json).jsonObject

    // ---- 读 ----

    @Test
    fun `未挂载读桥报明确错误`() = runTest {
        val outcome = commands(FakeRepo(), context = null).dispatch("getVariables", args("""{"type":"message"}"""))
        assertTrue(outcome is RichBridgeDispatcher.Outcome.Err)
        assertEquals(RichBridgeProtocol.ErrorCode.NOT_MOUNTED, (outcome as RichBridgeDispatcher.Outcome.Err).code)
    }

    @Test
    fun `非 message 作用域明确拒绝不装哑`() = runTest {
        val ctx = RichBridgeContext("m1")
        for (type in listOf("chat", "global", "character", "preset")) {
            val outcome = commands(FakeRepo(), ctx).dispatch("getVariables", args("""{"type":"$type"}"""))
            assertEquals(RichBridgeProtocol.ErrorCode.SCOPE_UNSUPPORTED, (outcome as RichBridgeDispatcher.Outcome.Err).code) {
                "type=$type 应报作用域不支持"
            }
        }
        // JSR 缺省 type=chat ⇒ 缺省同样拒绝（诚实：不悄悄改语义）
        val noType = commands(FakeRepo(), ctx).dispatch("getVariables", args("""{}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.SCOPE_UNSUPPORTED, (noType as RichBridgeDispatcher.Outcome.Err).code)
    }

    @Test
    fun `默认读继承链含自身`() = runTest {
        val repo = FakeRepo()
        repo.rows["m0"] = MessageVariable(messageId = "m0", statData = """{"好感度":[50,""]}""")
        repo.parentOf["m1"] = "m0"
        val outcome = commands(repo, RichBridgeContext("m1"))
            .dispatch("getVariables", args("""{"type":"message"}"""))
        val result = (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertEquals(50, result["好感度"]!!.jsonArray[0].jsonPrimitive.content.toInt())
    }

    @Test
    fun `显式 id 精确取不继承`() = runTest {
        val repo = FakeRepo()
        repo.rows["m0"] = MessageVariable(messageId = "m0", statData = """{"a":1}""")
        repo.rows["m2"] = MessageVariable(messageId = "m2", statData = "")
        repo.parentOf["m2"] = "m0"
        val ctx = RichBridgeContext("m1")
        val exact = commands(repo, ctx).dispatch("getVariables", args("""{"type":"message","message_id":"m0"}"""))
        assertEquals(1, (exact as RichBridgeDispatcher.Outcome.Ok).result.jsonObject["a"]!!.jsonPrimitive.content.toInt())
        // 空锚点行（无数据）精确取 = 空对象（不是继承）
        val anchor = commands(repo, ctx).dispatch("getVariables", args("""{"type":"message","message_id":"m2"}"""))
        assertEquals(0, (anchor as RichBridgeDispatcher.Outcome.Ok).result.jsonObject.size)
    }

    @Test
    fun `数字楼层按坏参拒绝`() = runTest {
        val outcome = commands(FakeRepo(), RichBridgeContext("m1"))
            .dispatch("getVariables", args("""{"type":"message","message_id":3}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.BAD_ARGS, (outcome as RichBridgeDispatcher.Outcome.Err).code)
    }

    @Test
    fun `getAllVariables 退化为同链继承视图`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"x":9}""")
        val outcome = commands(repo, RichBridgeContext("m1")).dispatch("getAllVariables", args("{}"))
        assertEquals(9, (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject["x"]!!.jsonPrimitive.content.toInt())
    }

    // ---- 写：合成 MVU 命令走真引擎 ----

    @Test
    fun `insertOrAssign 深合并数组整叶`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(
            messageId = "m1",
            statData = """{"a":1,"b":{"c":2},"好感度":[50,""]}""",
            rawUpdate = "<UpdateVariable>original</UpdateVariable>",
        )
        val outcome = commands(repo, RichBridgeContext("m1")).dispatch(
            "insertOrAssignVariables",
            args("""{"type":"message","variables":{"b":{"d":3},"e":[5],"好感度":60}}"""),
        )
        val result = (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertEquals(1, result["a"]!!.jsonPrimitive.content.toInt()) // 未动
        assertEquals(2, result["b"]!!.jsonObject["c"]!!.jsonPrimitive.content.toInt())
        assertEquals(3, result["b"]!!.jsonObject["d"]!!.jsonPrimitive.content.toInt())
        assertEquals(5, result["e"]!!.jsonArray[0].jsonPrimitive.content.toInt()) // 数组整叶（mergeWith 自定义器口径）
        // 已存在叶走 _.set 的 VWD 支：[50,""] 只改 [0]、保 [1] 描述位 ⇒ [60,""]（比 JSR 整叶替换更保 MVU 格式）
        assertEquals(60, result["好感度"]!!.jsonArray[0].jsonPrimitive.content.toInt())
        assertEquals("", result["好感度"]!!.jsonArray[1].jsonPrimitive.content)
        // 落库断言：statData = 结果 + rawUpdate 追加（原块 + 桥合成块 ⇒ 重演可复现）
        val row = repo.rows["m1"]!!
        assertEquals(result.toString(), row.statData)
        assertTrue(row.rawUpdate!!.contains("original"))
        assertTrue(row.rawUpdate!!.contains("_.set"))
        assertEquals(VariableUpdateStatus.Ok, row.status)
    }

    @Test
    fun `insertVariables 旧值胜只补缺`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"old":1}""")
        val outcome = commands(repo, RichBridgeContext("m1")).dispatch(
            "insertVariables",
            args("""{"type":"message","variables":{"old":99,"fresh":"new"}}"""),
        )
        val result = (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertEquals(1, result["old"]!!.jsonPrimitive.content.toInt()) // 旧值胜
        assertEquals("new", result["fresh"]!!.jsonPrimitive.content)
    }

    @Test
    fun `replaceVariables 根整替`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"old":1}""")
        val outcome = commands(repo, RichBridgeContext("m1"))
            .dispatch("replaceVariables", args("""{"type":"message","variables":{"new":2}}"""))
        val result = (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertNull(result["old"])
        assertEquals(2, result["new"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `deleteVariable 存在则删不存在则无操作`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"a":{"deep":1},"gone":0}""")
        val dispatcher = commands(repo, RichBridgeContext("m1"))
        val hit = dispatcher.dispatch("deleteVariable", args("""{"type":"message","variable_path":"a.deep"}"""))
        val hitResult = (hit as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertTrue(hitResult["delete_occurred"]!!.jsonPrimitive.content.toBoolean())
        assertNull(hitResult["variables"]!!.jsonObject["a"]!!.jsonObject["deep"])
        val miss = dispatcher.dispatch("deleteVariable", args("""{"type":"message","variable_path":"nope"}"""))
        val missResult = (miss as RichBridgeDispatcher.Outcome.Ok).result.jsonObject
        assertFalse(missResult["delete_occurred"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `写目标钉面板消息跨楼层拒`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"a":1}""")
        repo.rows["m2"] = MessageVariable(messageId = "m2", statData = """{"a":2}""")
        val outcome = commands(repo, RichBridgeContext("m1"))
            .dispatch("replaceVariables", args("""{"type":"message","message_id":"m2","variables":{}}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.WRITE_PINNED, (outcome as RichBridgeDispatcher.Outcome.Err).code)
        // m2 未被碰
        assertEquals("""{"a":2}""", repo.rows["m2"]!!.statData)
    }

    @Test
    fun `latest 与缺省写本面板楼层`() = runTest {
        val repo = FakeRepo()
        val dispatcher = commands(repo, RichBridgeContext("m1"))
        dispatcher.dispatch("replaceVariables", args("""{"type":"message","message_id":"latest","variables":{"ok":1}}"""))
        dispatcher.dispatch("insertOrAssignVariables", args("""{"type":"message","variables":{"two":2}}"""))
        val row = repo.rows["m1"]!!
        assertEquals(1, resultTree(row.statData)["ok"]!!.jsonPrimitive.content.toInt())
        assertEquals(2, resultTree(row.statData)["two"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `空合并无操作不落库`() = runTest {
        val repo = FakeRepo()
        repo.rows["m1"] = MessageVariable(messageId = "m1", statData = """{"a":1}""", rawUpdate = "orig")
        val outcome = commands(repo, RichBridgeContext("m1"))
            .dispatch("insertOrAssignVariables", args("""{"type":"message","variables":{}}"""))
        assertEquals(1, (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject["a"]!!.jsonPrimitive.content.toInt())
        assertEquals("orig", repo.rows["m1"]!!.rawUpdate) // 未动
    }

    @Test
    fun `无行写新建行`() = runTest {
        val repo = FakeRepo()
        repo.rows["m0"] = MessageVariable(messageId = "m0", statData = """{"inherit":true}""")
        repo.parentOf["m1"] = "m0"
        commands(repo, RichBridgeContext("m1"))
            .dispatch("insertOrAssignVariables", args("""{"type":"message","variables":{"own":1}}"""))
        val row = repo.rows["m1"]!!
        assertTrue(row.statData.contains("inherit")) // 继承底 + 新叶
        assertTrue(row.statData.contains("own"))
        assertEquals("m1", row.messageId)
    }

    @Test
    fun `坏参数形状逐项报 BAD_ARGS`() = runTest {
        val dispatcher = commands(FakeRepo(), RichBridgeContext("m1"))
        val noVars = dispatcher.dispatch("replaceVariables", args("""{"type":"message"}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.BAD_ARGS, (noVars as RichBridgeDispatcher.Outcome.Err).code)
        val varsNotObject = dispatcher.dispatch("replaceVariables", args("""{"type":"message","variables":[1]}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.BAD_ARGS, (varsNotObject as RichBridgeDispatcher.Outcome.Err).code)
        val noPath = dispatcher.dispatch("deleteVariable", args("""{"type":"message"}"""))
        assertEquals(RichBridgeProtocol.ErrorCode.BAD_ARGS, (noPath as RichBridgeDispatcher.Outcome.Err).code)
    }
}

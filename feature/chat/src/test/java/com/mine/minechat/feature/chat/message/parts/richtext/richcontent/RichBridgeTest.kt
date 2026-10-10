package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * T12 通用桥：协议编解码 + 分发器白名单/错误折算（纯 JVM；变量命令语义见 [MvuBridgeCommandsTest]，
 * WebView 传输面 = androidTest，装机通道故障期未实测——台账已记）。
 */
class RichBridgeTest {

    // ---- 协议编解码 ----

    @Test
    fun `解码合法调用`() {
        val call = RichBridgeProtocol.decodeCall(
            """{"kind":"bridge-call","reqId":"b1","cmd":"getVariables","args":{"type":"message"}}""",
        )
        assertEquals("b1", call?.reqId)
        assertEquals("getVariables", call?.cmd)
        assertEquals("message", call?.args?.get("type")?.jsonPrimitive?.content)
    }

    @Test
    fun `缺 args 视为空对象`() {
        val call = RichBridgeProtocol.decodeCall("""{"kind":"bridge-call","reqId":"b2","cmd":"x"}""")
        assertEquals(0, (call?.args as? JsonObject)?.size)
    }

    @Test
    fun `坏输入一律 null 不抛`() {
        assertNull(RichBridgeProtocol.decodeCall("not json"))
        assertNull(RichBridgeProtocol.decodeCall("""{"kind":"render"}""")) // 非 bridge-call
        assertNull(RichBridgeProtocol.decodeCall("""{"kind":"bridge-call","cmd":"x"}""")) // 缺 reqId
        assertNull(RichBridgeProtocol.decodeCall("""{"kind":"bridge-call","reqId":"b"}""")) // 缺 cmd
        assertNull(RichBridgeProtocol.decodeCall("""[1,2]""")) // 非对象根
    }

    @Test
    fun `回执编码字段齐`() {
        val ok = Json.parseToJsonElement(RichBridgeProtocol.encodeReplyOk("b1", Json.parseToJsonElement("""{"a":1}""")))
            .jsonObject
        assertEquals("bridge-reply", ok["kind"]!!.jsonPrimitive.content)
        assertEquals("b1", ok["reqId"]!!.jsonPrimitive.content)
        assertTrue(ok["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(1, ok["result"]!!.jsonObject["a"]!!.jsonPrimitive.content.toInt())

        val err = Json.parseToJsonElement(
            RichBridgeProtocol.encodeReplyError("b2", RichBridgeProtocol.ErrorCode.SCOPE_UNSUPPORTED, "域不开"),
        ).jsonObject
        assertEquals("scope-unsupported", err["code"]!!.jsonPrimitive.content)
        assertFalse(err["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("域不开", err["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `坏包 reqId 抠取兜底`() {
        assertEquals("b9", RichBridgeProtocol.peekReqId("""{"kind":"bridge-call","reqId":"b9","cmd":"""))
        assertEquals("", RichBridgeProtocol.peekReqId("完全不是 JSON"))
    }

    // ---- 分发器：白名单 / 错误折算 / 公用注册扩展 ----

    @Test
    fun `未注册命令按白名单拒绝`() = runTest {
        val dispatcher = RichBridgeDispatcher()
        val outcome = dispatcher.dispatch("getVariables", JsonObject(emptyMap()))
        assertTrue(outcome is RichBridgeDispatcher.Outcome.Err)
        outcome as RichBridgeDispatcher.Outcome.Err
        assertEquals(RichBridgeProtocol.ErrorCode.UNKNOWN_COMMAND, outcome.code)
        assertTrue(outcome.reason.contains("getVariables"))
    }

    @Test
    fun `注册命令透传结果`() = runTest {
        val dispatcher = RichBridgeDispatcher()
        dispatcher.register("echo") { args -> args }
        val outcome = dispatcher.dispatch("echo", JsonObject(mapOf("k" to kotlinx.serialization.json.JsonPrimitive("v"))))
        assertTrue(outcome is RichBridgeDispatcher.Outcome.Ok)
        assertEquals("v", (outcome as RichBridgeDispatcher.Outcome.Ok).result.jsonObject["k"]!!.jsonPrimitive.content)
    }

    @Test
    fun `桥异常按携带码折算`() = runTest {
        val dispatcher = RichBridgeDispatcher()
        dispatcher.register("boom") { _ ->
            throw RichBridgeException(RichBridgeProtocol.ErrorCode.BAD_ARGS, "参数就是不行")
        }
        val outcome = dispatcher.dispatch("boom", JsonObject(emptyMap()))
        assertTrue(outcome is RichBridgeDispatcher.Outcome.Err)
        outcome as RichBridgeDispatcher.Outcome.Err
        assertEquals(RichBridgeProtocol.ErrorCode.BAD_ARGS, outcome.code)
        assertEquals("参数就是不行", outcome.reason)
    }

    @Test
    fun `意外异常兜底 INTERNAL 不静默`() = runTest {
        val dispatcher = RichBridgeDispatcher()
        dispatcher.register("crash") { _ -> error("段错误") }
        val outcome = dispatcher.dispatch("crash", JsonObject(emptyMap()))
        assertTrue(outcome is RichBridgeDispatcher.Outcome.Err)
        assertEquals(RichBridgeProtocol.ErrorCode.INTERNAL, (outcome as RichBridgeDispatcher.Outcome.Err).code)
        assertTrue(outcome.reason.contains("段错误"))
    }

    @Test
    fun `协议全链字符串闭环（模拟 mount 无 WebView）`() = runTest {
        // decode → dispatch → encode：mount 层做的三件事在纯 JVM 拼一遍（传输面留 androidTest）
        val dispatcher = RichBridgeDispatcher()
        dispatcher.register("ping") { _ -> kotlinx.serialization.json.JsonPrimitive("pong") }
        val text = """{"kind":"bridge-call","reqId":"r7","cmd":"ping"}"""
        val call = requireNotNull(RichBridgeProtocol.decodeCall(text))
        val reply = when (val outcome = dispatcher.dispatch(call.cmd, call.args)) {
            is RichBridgeDispatcher.Outcome.Ok -> RichBridgeProtocol.encodeReplyOk(call.reqId, outcome.result)
            is RichBridgeDispatcher.Outcome.Err -> RichBridgeProtocol.encodeReplyError(call.reqId, outcome.code, outcome.reason)
        }
        val decoded = Json.parseToJsonElement(reply).jsonObject
        assertEquals("r7", decoded["reqId"]!!.jsonPrimitive.content)
        assertEquals("pong", decoded["result"]!!.jsonPrimitive.content)
    }
}

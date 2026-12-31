package com.mine.mio.core.websandbox

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

// 公共沙箱桥单测：协议编解码 + 分发器白名单/错误折算 + 全链字符串闭环。
class SandboxBridgeTest {

    @Test
    fun `解码合法调用`() {
        val call = SandboxBridgeProtocol.decodeCall(
            """{"kind":"bridge-call","reqId":"b1","cmd":"invoke","args":{"fn":"ping"}}""",
        )
        assertEquals("b1", call?.reqId)
        assertEquals("invoke", call?.cmd)
        assertEquals("ping", call?.args?.get("fn")?.jsonPrimitive?.content)
    }

    @Test
    fun `缺 args 视为空对象`() {
        val call = SandboxBridgeProtocol.decodeCall("""{"kind":"bridge-call","reqId":"b2","cmd":"x"}""")
        assertEquals(0, call?.args?.size)
    }

    @Test
    fun `坏输入一律 null 不抛`() {
        assertNull(SandboxBridgeProtocol.decodeCall("not json"))
        assertNull(SandboxBridgeProtocol.decodeCall("""{"kind":"render"}"""))
        assertNull(SandboxBridgeProtocol.decodeCall("""{"kind":"bridge-call","cmd":"x"}"""))
        assertNull(SandboxBridgeProtocol.decodeCall("""{"kind":"bridge-call","reqId":"b"}"""))
        assertNull(SandboxBridgeProtocol.decodeCall("""[1,2]"""))
    }

    @Test
    fun `回执编码字段齐`() {
        val ok = Json.parseToJsonElement(SandboxBridgeProtocol.encodeReplyOk("b1", Json.parseToJsonElement("""{"a":1}""")))
            .jsonObject
        assertEquals("bridge-reply", ok["kind"]!!.jsonPrimitive.content)
        assertEquals("b1", ok["reqId"]!!.jsonPrimitive.content)
        assertTrue(ok["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(1, ok["result"]!!.jsonObject["a"]!!.jsonPrimitive.content.toInt())

        val err = Json.parseToJsonElement(
            SandboxBridgeProtocol.encodeReplyError("b2", SandboxBridgeProtocol.ErrorCode.SCOPE_UNSUPPORTED, "域不开"),
        ).jsonObject
        assertEquals("scope-unsupported", err["code"]!!.jsonPrimitive.content)
        assertFalse(err["ok"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("域不开", err["error"]!!.jsonPrimitive.content)
    }

    @Test
    fun `坏包 reqId 抠取兜底`() {
        assertEquals("b9", SandboxBridgeProtocol.peekReqId("""{"kind":"bridge-call","reqId":"b9","cmd":"""))
        assertEquals("", SandboxBridgeProtocol.peekReqId("完全不是 JSON"))
    }

    @Test
    fun `未注册命令按白名单拒绝`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        val outcome = dispatcher.dispatch("getVariables", JsonObject(emptyMap()))
        assertTrue(outcome is SandboxBridgeDispatcher.Outcome.Err)
        outcome as SandboxBridgeDispatcher.Outcome.Err
        assertEquals(SandboxBridgeProtocol.ErrorCode.UNKNOWN_COMMAND, outcome.code)
        assertTrue(outcome.reason.contains("getVariables"))
    }

    @Test
    fun `注册命令透传结果`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        dispatcher.register("echo") { args -> args }
        val outcome = dispatcher.dispatch("echo", JsonObject(mapOf("k" to JsonPrimitive("v"))))
        assertTrue(outcome is SandboxBridgeDispatcher.Outcome.Ok)
        assertEquals("v", (outcome as SandboxBridgeDispatcher.Outcome.Ok).result.jsonObject["k"]!!.jsonPrimitive.content)
    }

    @Test
    fun `桥异常按携带码折算`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        dispatcher.register("boom") { _ ->
            throw SandboxBridgeException(SandboxBridgeProtocol.ErrorCode.BAD_ARGS, "参数就是不行")
        }
        val outcome = dispatcher.dispatch("boom", JsonObject(emptyMap()))
        assertTrue(outcome is SandboxBridgeDispatcher.Outcome.Err)
        outcome as SandboxBridgeDispatcher.Outcome.Err
        assertEquals(SandboxBridgeProtocol.ErrorCode.BAD_ARGS, outcome.code)
        assertEquals("参数就是不行", outcome.reason)
    }

    @Test
    fun `意外异常兜底 INTERNAL 不静默`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        dispatcher.register("crash") { _ -> error("段错误") }
        val outcome = dispatcher.dispatch("crash", JsonObject(emptyMap()))
        assertTrue(outcome is SandboxBridgeDispatcher.Outcome.Err)
        assertEquals(SandboxBridgeProtocol.ErrorCode.INTERNAL, (outcome as SandboxBridgeDispatcher.Outcome.Err).code)
        assertTrue(outcome.reason.contains("段错误"))
    }

    @Test
    fun `协议全链字符串闭环`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        dispatcher.register("ping") { _ -> JsonPrimitive("pong") }
        val text = """{"kind":"bridge-call","reqId":"r7","cmd":"ping"}"""
        val call = requireNotNull(SandboxBridgeProtocol.decodeCall(text))
        val reply = when (val outcome = dispatcher.dispatch(call.cmd, call.args)) {
            is SandboxBridgeDispatcher.Outcome.Ok -> SandboxBridgeProtocol.encodeReplyOk(call.reqId, outcome.result)
            is SandboxBridgeDispatcher.Outcome.Err -> SandboxBridgeProtocol.encodeReplyError(call.reqId, outcome.code, outcome.reason)
        }
        val decoded = Json.parseToJsonElement(reply).jsonObject
        assertEquals("r7", decoded["reqId"]!!.jsonPrimitive.content)
        assertEquals("pong", decoded["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun `分发器必重抛 CancellationException 与 Error 绝不静默吞掉`() = runTest {
        val dispatcher = SandboxBridgeDispatcher()
        dispatcher.register("cancel") { _ -> throw CancellationException("cancelled") }
        dispatcher.register("fatal") { _ -> throw AssertionError("fatal error") }

        var caughtCancel = false
        try {
            dispatcher.dispatch("cancel", JsonObject(emptyMap()))
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel, "CancellationException must propagate")

        var caughtError = false
        try {
            dispatcher.dispatch("fatal", JsonObject(emptyMap()))
        } catch (_: AssertionError) {
            caughtError = true
        }
        assertTrue(caughtError, "java.lang.Error must propagate")
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `SandboxBridgeMount 拒绝非主帧 iframe 消息且仅接受主帧消息`() = runTest {
        var calls = 0
        val dispatcher = SandboxBridgeDispatcher().apply {
            register("ping") { _ ->
                calls++
                JsonPrimitive("pong")
            }
        }
        val mount = SandboxBridgeMount(
            scope = this,
            dispatcher = dispatcher,
            allowedOriginRules = setOf("https://plugin.mio.local"),
        )
        val replies = mutableListOf<String>()
        val msg = """{"kind":"bridge-call","reqId":"r1","cmd":"ping"}"""

        // 反例：isMainFrame = false（子 iframe）必须直接拒收，不入分发、不回执
        assertFalse(mount.handleMessage(msg, isMainFrame = false) { replies += it })
        advanceUntilIdle()
        assertEquals(0, calls)
        assertTrue(replies.isEmpty())

        // 正例：isMainFrame = true 正常分发并回执
        assertTrue(mount.handleMessage(msg, isMainFrame = true) { replies += it })
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(1, replies.size)
        val replyObj = Json.parseToJsonElement(replies.single()).jsonObject
        assertEquals("pong", replyObj["result"]!!.jsonPrimitive.content)
    }

    @Test
    fun `SandboxMountSlot 的 detach(wrongView) 绝不误拆当前活跃视图`() {
        val slot = SandboxMountSlot<Any>()
        val view1 = Any()
        val view2 = Any()
        val detached = mutableListOf<Any>()
        val attached = mutableListOf<Any>()

        slot.attach(view1, detachCurrent = { detached += it }, attachNext = { attached += it })
        assertSame(view1, slot.current)

        // 重载切换到 view2：自动卸载 view1 并挂上 view2
        slot.attach(view2, detachCurrent = { detached += it }, attachNext = { attached += it })
        assertSame(view2, slot.current)
        assertEquals(listOf(view1), detached)

        // 反例：旧 view1 延迟触发 onDispose -> detach(view1) 不得拆掉活跃中的 view2
        assertFalse(slot.detach(expected = view1, detachCurrent = { detached += it }))
        assertSame(view2, slot.current)
        assertEquals(listOf(view1), detached)

        // 正例：精确传入当前 view2 或 null 可正常卸载
        assertTrue(slot.detach(expected = view2, detachCurrent = { detached += it }))
        assertNull(slot.current)
        assertEquals(listOf(view1, view2), detached)
    }
}

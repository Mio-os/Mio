package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserTraceCall
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.device.HeadlessDeviceBackend
import com.mine.mio.core.device.DeviceShellResult
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.LinuxEnvStatus
import com.mine.mio.core.model.RootfsImageInfo
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Wave 2D Android Kotlin FFI 桥接加固回归单测：
 * - [P0-10] `MioRustNative.nativeStartServer` 可空返回与脏 JSON 安全降级（绝不抛未捕获 NPE）；
 * - [P1-3] `AndroidRustHostBridge.dispatch` 透传 `CancellationException` + `MineLog.e` 记录非取消异常；
 * - [P1-3] `str`/`optStr`/`optBool`/`optInt`/`optLong`/`optDouble` 与同源桥接免疫 object/array 脏 JSON；
 * - [P1-3] `AndroidProotSandboxBridge`（及 `run_adb_shell`）256 KiB UTF-8 输出上限与完整码点截断；
 * - [P2-2] `buildAndroidActCommand` 的 `scroll_to` `needsNode` 与 Rust `browser_action_tools.rs:291` 对齐。
 */
class AndroidRustCoreBridgeHardeningTest {
    private val json = Json { ignoreUnknownKeys = true }

    private open class StubBrowserBackend : BrowserBackend {
        override val platform: HostPlatform = HostPlatform.ANDROID
        override suspend fun sessionStatus(): JsonObject = buildJsonObject {}
        override suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean): JsonObject = buildJsonObject {}
        override suspend fun sessionClose(): JsonObject = buildJsonObject {}
        override suspend fun tabsList(): JsonObject = buildJsonObject {}
        override suspend fun tabNew(sessionId: String, rawUrl: String?, desktop: Boolean?): BrowserResult = BrowserResult("ready")
        override suspend fun tabSwitch(tabId: String): JsonObject = buildJsonObject {}
        override suspend fun tabClose(tabId: String): JsonObject = buildJsonObject {}
        override suspend fun open(sessionId: String, rawUrl: String, newTab: Boolean, desktop: Boolean?, trace: BrowserTraceCall?): BrowserResult = BrowserResult("ready")
        override suspend fun observe(sessionId: String, arguments: JsonObject, trace: BrowserTraceCall?): BrowserResult = BrowserResult("ready")
        override suspend fun readPageContent(sessionId: String, request: BrowserReadRequest): Pair<String, BrowserReadOutcome> = error("unused")
        override suspend fun captureScreenshot(sessionId: String, grid: Boolean, numbers: Boolean, quality: Int): Pair<JsonObject, String?> = buildJsonObject {} to null
        override suspend fun waitFor(sessionId: String, condition: String, value: String, timeoutMs: Long): JsonObject = buildJsonObject {}
        override suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall?): BrowserResult = BrowserResult("dispatched")
        override suspend fun navigate(sessionId: String, action: BrowserHistoryAction, trace: BrowserTraceCall?): BrowserResult = BrowserResult("dispatched")
        override suspend fun pressKey(sessionId: String, keyName: String): JsonObject = buildJsonObject {}
        override suspend fun touch(sessionId: String, action: String, x: Int?, y: Int?, fromX: Int?, fromY: Int?, toX: Int?, toY: Int?, durationMs: Long?): JsonObject = buildJsonObject {}
        override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject = buildJsonObject { put("status", "ready"); put("result", "null") }
        override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject = buildJsonObject {}
        override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject = buildJsonObject {}
    }

    @Test
    fun `nativeStartServer decoder handles null, blank, invalid, and valid JSON without NPE`() {
        val logged = mutableListOf<Triple<MineLog.Level, String, String>>()
        MineLog.install { level, tag, message, _ -> logged += Triple(level, tag, message) }
        try {
            // 反例 1：JNI 返回 null 时安全降级为 ok=false，绝不抛出 NPE
            val nullRes = MioRustNative.decodeStartServerResult(null)
            assertFalse(nullRes.ok)
            assertEquals("Rust nativeStartServer returned null", nullRes.error)
            assertEquals(0L, nullRes.handle)

            // 反例 2：空串 / 纯空白返回 ok=false
            for (blank in listOf("", "   \n\t ")) {
                val blankRes = MioRustNative.decodeStartServerResult(blank)
                assertFalse(blankRes.ok)
                assertNotNull(blankRes.error)
                assertTrue(blankRes.error!!.contains("blank"))
            }

            // 反例 3：畸形 JSON / 缺必填字段 / JSON null / 数组均安全返回 ok=false
            for (bad in listOf("{broken", "[]", "null", "{}")) {
                val invalidRes = MioRustNative.decodeStartServerResult(bad)
                assertFalse(invalidRes.ok, "expected ok=false for $bad")
                assertNotNull(invalidRes.error)
                assertTrue(invalidRes.error!!.contains("invalid JSON"), "unexpected error: ${invalidRes.error}")
            }
            assertTrue(logged.all { it.first == MineLog.Level.E && it.second == "MioRustNative" })

            // 正例 1：合法启动 JSON 正常解码并忽略未来扩展字段
            val okRes = MioRustNative.decodeStartServerResult(
                """{"ok":true,"handle":7,"baseUrl":"http://127.0.0.1:4321","token":"secret","port":4321,"nodeId":"node-1","nodeName":"Mio Android","futureField":true}""",
            )
            assertTrue(okRes.ok)
            assertEquals(7L, okRes.handle)
            assertEquals("http://127.0.0.1:4321", okRes.baseUrl)
            assertEquals("secret", okRes.token)
            assertEquals(4321, okRes.port)
            assertEquals("node-1", okRes.nodeId)
            assertEquals("Mio Android", okRes.nodeName)
            assertNull(okRes.error)

            // 正例 2：合法失败 JSON 原样保留 Rust 错误消息
            val errRes = MioRustNative.decodeStartServerResult("""{"ok":false,"error":"bind failed"}""")
            assertFalse(errRes.ok)
            assertEquals("bind failed", errRes.error)
        } finally {
            MineLog.reset()
        }
    }

    @Test
    fun `dispatch rethrows CancellationException and logs non-cancellation failures via MineLog_e`() {
        val logged = mutableListOf<Triple<MineLog.Level, String, String>>()
        MineLog.install { level, tag, message, _ -> logged += Triple(level, tag, message) }
        try {
            val bridge = AndroidRustHostBridge(
                privilegedExecProvider = { req ->
                    when (req.command) {
                        "cancel" -> throw CancellationException("coroutine cancelled")
                        "boom" -> throw IllegalStateException("unexpected bridge crash")
                        else -> PrivilegedExecResult(exitCode = 0, output = "ok")
                    }
                },
            )

            // 正例：成功调用不记错误日志
            val okResp = json.parseToJsonElement(
                bridge.dispatch("workenv", "privileged_exec", """{"target":"adb","command":"ok"}"""),
            ).jsonObject
            assertTrue(okResp["ok"]!!.jsonPrimitive.boolean)
            assertTrue(logged.isEmpty())

            // 反例 1：CancellationException 必须原样重抛，绝不静默吞掉
            assertThrows(CancellationException::class.java) {
                bridge.dispatch("workenv", "privileged_exec", """{"target":"adb","command":"cancel"}""")
            }
            assertTrue(logged.isEmpty(), "CancellationException must not be logged as MineLog.e")

            // 反例 2：非取消异常返回 ok=false 且必经 MineLog.e 记录
            val errResp = json.parseToJsonElement(
                bridge.dispatch("workenv", "privileged_exec", """{"target":"adb","command":"boom"}"""),
            ).jsonObject
            assertFalse(errResp["ok"]!!.jsonPrimitive.boolean)
            assertEquals("unexpected bridge crash", errResp["error"]!!.jsonPrimitive.content)
            assertEquals(1, logged.size)
            assertEquals(MineLog.Level.E, logged[0].first)
            assertEquals("AndroidRustHostBridge", logged[0].second)
            assertTrue(logged[0].third.contains("workenv/privileged_exec"))

            // 反例 3：顶层非对象 JSON payload 返回 ok=false 并记录 MineLog.e，不崩溃
            val arrPayload = json.parseToJsonElement(
                bridge.dispatch("workenv", "capabilities", "[1,2,3]"),
            ).jsonObject
            assertFalse(arrPayload["ok"]!!.jsonPrimitive.boolean)
            assertEquals(2, logged.size)
        } finally {
            MineLog.reset()
        }
    }

    @Test
    fun `safe JSON primitive helpers return defaults cleanly on dirty object and array payloads`() {
        val validObj = json.parseToJsonElement(
            """{"s":"hello","b":true,"i":42,"l":9999999999,"d":0.75}""",
        ).jsonObject
        assertEquals("hello", validObj.str("s"))
        assertEquals("hello", validObj.optStr("s"))
        assertEquals(true, validObj.optBool("b"))
        assertEquals(42, validObj.optInt("i"))
        assertEquals(9999999999L, validObj.optLong("l"))
        assertEquals(0.75, validObj.optDouble("d"))

        val dirtyObj = json.parseToJsonElement(
            """{
                "nullVal": null,
                "blankVal": "   ",
                "objVal": {"nested": 1},
                "arrVal": [1, 2, 3],
                "badNum": "not-a-number"
            }""",
        ).jsonObject
        for (key in listOf("missing", "nullVal", "objVal", "arrVal")) {
            assertEquals("", dirtyObj.str(key), "str($key)")
            assertNull(dirtyObj.optStr(key), "optStr($key)")
            assertNull(dirtyObj.optBool(key), "optBool($key)")
            assertNull(dirtyObj.optInt(key), "optInt($key)")
            assertNull(dirtyObj.optLong(key), "optLong($key)")
            assertNull(dirtyObj.optDouble(key), "optDouble($key)")
        }
        assertNull(dirtyObj.optStr("blankVal"))
        assertNull(dirtyObj.optBool("badNum"))
        assertNull(dirtyObj.optInt("badNum"))
        assertNull(dirtyObj.optLong("badNum"))
        assertNull(dirtyObj.optDouble("badNum"))

        // 端到端验证 device / workenv / host_fs / linux_env / system 遇到脏对象/数组字段不崩溃
        var seenTap: String? = null
        var seenLongPressMs: Long? = null
        var seenSwipe: Pair<String, Float>? = null
        var seenProot: ProotLaunchRequest? = null
        var seenPrivTimeout: Long? = null
        var seenMaxEntries: Int? = null
        var seenWakeup: Long? = -1L
        val queriedEnvIds = mutableListOf<String>()

        val fakeDevice = object : DeviceBackend by HeadlessDeviceBackend(HostPlatform.ANDROID) {
            override suspend fun tap(x: Int, y: Int, button: String, doubleClick: Boolean): DeviceOpResult<String> {
                seenTap = "$x,$y,$button,$doubleClick"
                return DeviceOpResult.Ok("ok")
            }

            override suspend fun longPress(x: Int, y: Int, durationMs: Long): DeviceOpResult<String> {
                seenLongPressMs = durationMs
                return DeviceOpResult.Ok("ok")
            }

            override suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> {
                seenSwipe = direction to distance
                return DeviceOpResult.Ok("ok")
            }
        }
        val fakeHostFs = object : AndroidHostFsDelegate {
            override fun defaultWorkspaceDir(): String = "/tmp"
            override suspend fun browseRoots(workenvId: String) = HostDirectoryRoots("Android", roots = emptyList())
            override suspend fun listDirectories(workenvId: String, path: String, includeFiles: Boolean) =
                HostDirectoryListing(path, entries = emptyList())
            override suspend fun createDirectory(workenvId: String, parentPath: String, name: String): String? = null
            override suspend fun resolveDefaultDir(rawPath: String): String? = rawPath
            override suspend fun privilegedListDir(path: String, maxEntries: Int): List<PrivilegedDirItem> {
                seenMaxEntries = maxEntries
                return emptyList()
            }
        }
        val fakeLinuxEnv = object : LinuxEnvRepository {
            override val defaultContainerUrl: String = "https://example.test/alpine.tar.gz"
            override val status: Flow<Map<String, LinuxEnvStatus>> = MutableStateFlow(emptyMap())
            override val installFailures: Flow<Map<String, String>> = MutableStateFlow(emptyMap())
            override suspend fun install(envId: String, url: String): String? = null
            override fun startInstall(envId: String, url: String): Boolean = true
            override fun clearInstallFailure(envId: String) {}
            override suspend fun reinstall(envId: String, url: String): String? = null
            override suspend fun uninstall(envId: String): String? = null
            override suspend fun imageInfo(envId: String): RootfsImageInfo? = null
            override fun statusOf(envId: String): LinuxEnvStatus {
                queriedEnvIds += envId
                return LinuxEnvStatus.NotInstalled
            }
            override fun containerPath(envId: String): String = "/tmp/$envId"
        }

        val bridge = AndroidRustHostBridge(
            deviceProvider = { fakeDevice },
            prootLaunchSpecProvider = { req ->
                seenProot = req
                ProotLaunchSpecResult(argv = listOf("/bin/sh"), env = emptyMap())
            },
            privilegedExecProvider = { req ->
                seenPrivTimeout = req.timeoutMs
                PrivilegedExecResult(exitCode = 0, output = "ok")
            },
            hostFsProvider = { fakeHostFs },
            linuxEnvProvider = { fakeLinuxEnv },
            wakeupScheduler = { seenWakeup = it },
        )

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("device", "tap", """{"x":{"bad":1},"y":[2],"button":{"a":1},"doubleClick":[true]}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals("0,0,left,false", seenTap)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("device", "long_press", """{"x":[],"y":{},"durationMs":{"ms":999}}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals(800L, seenLongPressMs)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("device", "swipe", """{"direction":[1],"distance":{"d":1}}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals("up" to 0.5f, seenSwipe)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch(
                    "workenv",
                    "proot_launch_spec",
                    """{"workenvId":{"bad":1},"sandboxStrict":[],"allowNetwork":{},"command":"ls"}""",
                ),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertNull(seenProot?.workenvId)
        assertEquals(true, seenProot?.sandboxStrict)
        assertEquals(true, seenProot?.allowNetwork)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch(
                    "workenv",
                    "privileged_exec",
                    """{"target":"adb","workenvId":[1],"timeoutMs":{"ms":1},"command":"id"}""",
                ),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals(15_000L, seenPrivTimeout)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("host_fs", "priv_list_dir", """{"path":"/data","maxEntries":["bad"]}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals(500, seenMaxEntries)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("linux_env", "snapshot", """{"envIds":["env-good",{"bad":1},["bad"],null,""]}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertEquals(listOf("env-good"), queriedEnvIds)

        assertTrue(
            json.parseToJsonElement(
                bridge.dispatch("system", "schedule_wakeup", """{"nextFireAtMs":{"bad":1}}"""),
            ).jsonObject["ok"]!!.jsonPrimitive.boolean,
        )
        assertNull(seenWakeup)
    }

    @Test
    fun `privileged_exec and run_adb_shell cap oversized stdout and stderr to 256 KiB with truncation marker`() {
        val maxBytes = AndroidProotSandboxBridge.MAX_PRIVILEGED_OUTPUT_BYTES
        val marker = AndroidProotSandboxBridge.OUTPUT_TRUNCATION_MARKER
        assertEquals(256 * 1024, maxBytes)

        // 正例 1：小输出原样透传
        val small = "stdout line\nstderr warning\n"
        assertEquals(small, AndroidProotSandboxBridge.capBridgeOutput(small))

        // 正例 2：恰好等于 256 KiB 的输出原样透传（不误截断）
        val exact = "a".repeat(maxBytes)
        assertEquals(exact, AndroidProotSandboxBridge.capBridgeOutput(exact))

        // 反例 1：超长 ASCII stdout+stderr 输出经 privileged_exec 回传被严格截断在 256 KiB 内并带标记
        val oversizedAscii = "STDOUT:".repeat(30_000) + "\n" + "STDERR:".repeat(30_000)
        assertTrue(oversizedAscii.toByteArray(Charsets.UTF_8).size > maxBytes)
        val bridge = AndroidRustHostBridge(
            privilegedExecProvider = {
                PrivilegedExecResult(exitCode = 0, output = oversizedAscii, timedOut = false)
            },
            deviceProvider = {
                object : DeviceBackend by HeadlessDeviceBackend(HostPlatform.ANDROID) {
                    override suspend fun runAdbShell(command: String, timeoutMs: Long): DeviceOpResult<DeviceShellResult> =
                        DeviceOpResult.Ok(DeviceShellResult(exitCode = 0, output = oversizedAscii))
                }
            },
        )
        val privResp = json.parseToJsonElement(
            bridge.dispatch("workenv", "privileged_exec", """{"target":"root","command":"logcat -d"}"""),
        ).jsonObject
        assertTrue(privResp["ok"]!!.jsonPrimitive.boolean)
        val privOut = privResp["data"]!!.jsonObject["output"]!!.jsonPrimitive.content
        assertTrue(privOut.endsWith(marker), "expected truncation marker at end")
        assertTrue(privOut.toByteArray(Charsets.UTF_8).size <= maxBytes)

        // 反例 2：同源 device/run_adb_shell 超长输出同样受 256 KiB 上限保护
        val adbResp = json.parseToJsonElement(
            bridge.dispatch("device", "run_adb_shell", """{"command":"logcat -d"}"""),
        ).jsonObject
        assertTrue(adbResp["ok"]!!.jsonPrimitive.boolean)
        val adbOut = adbResp["data"]!!.jsonObject["output"]!!.jsonPrimitive.content
        assertTrue(adbOut.endsWith(marker))
        assertTrue(adbOut.toByteArray(Charsets.UTF_8).size <= maxBytes)

        // 反例 3：多字节 CJK（3B/字符）与 4 字节 Emoji（UTF-16 代理对）截断不超 256 KiB 且不拆裂代理对
        val oversizedCjk = "中".repeat(120_000) // 360,000 UTF-8 bytes
        val cappedCjk = AndroidProotSandboxBridge.capBridgeOutput(oversizedCjk)
        assertTrue(cappedCjk.endsWith(marker))
        assertTrue(cappedCjk.toByteArray(Charsets.UTF_8).size <= maxBytes)

        val oversizedEmoji = "😀".repeat(80_000) // 320,000 UTF-8 bytes
        val cappedEmoji = AndroidProotSandboxBridge.capBridgeOutput(oversizedEmoji)
        assertTrue(cappedEmoji.endsWith(marker))
        assertTrue(cappedEmoji.toByteArray(Charsets.UTF_8).size <= maxBytes)
        val prefix = cappedEmoji.removeSuffix(marker)
        assertFalse(prefix.last().isHighSurrogate(), "truncation must not split UTF-16 surrogate pair")
    }

    @Test
    fun `browser scroll_to requires target node aligned with Rust while plain scroll stays targetless`() {
        val captured = mutableListOf<JsonObject>()
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : StubBrowserBackend() {
                    override suspend fun act(
                        sessionId: String,
                        command: JsonObject,
                        waitText: String,
                        trace: BrowserTraceCall?,
                    ): BrowserResult {
                        captured += command
                        return BrowserResult("dispatched")
                    }
                }
            },
        )

        // 反例：无 target/locator（及空串/null/脏对象/缺 by 的 locator）的 scroll_to 必被 needsNode 拒收，不调用 backend.act
        val badScrollToPayloads = listOf(
            """{"action":"scroll_to"}""",
            """{"action":"scroll_to","direction":"down"}""",
            """{"action":"scroll_to","target":""}""",
            """{"action":"scroll_to","target":null}""",
            """{"action":"scroll_to","target":{"bad":1}}""",
            """{"action":"scroll_to","locator":["bad"]}""",
            """{"action":"scroll_to","locator":{"value":"底部"}}""",
        )
        for (payload in badScrollToPayloads) {
            val resp = json.parseToJsonElement(bridge.dispatch("browser", "act", payload)).jsonObject
            assertFalse(resp["ok"]!!.jsonPrimitive.boolean, "must reject targetless scroll_to: $payload")
            assertEquals("scroll_to 需要提供 locator 或 target。", resp["error"]!!.jsonPrimitive.content)
        }
        assertTrue(captured.isEmpty(), "rejected scroll_to calls must never invoke BrowserBackend.act")

        // 正例 1：带 CSS target 的 scroll_to 放行
        val cssResp = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"scroll_to","target":"#footer"}"""),
        ).jsonObject
        assertTrue(cssResp["ok"]!!.jsonPrimitive.boolean, "$cssResp")
        assertEquals("scroll_to", captured[0]["action"]!!.jsonPrimitive.content)
        assertEquals("css", captured[0]["locator"]!!.jsonObject["by"]!!.jsonPrimitive.content)
        assertEquals("#footer", captured[0]["locator"]!!.jsonObject["value"]!!.jsonPrimitive.content)

        // 正例 2：带 observe 引用 target（docId:id）的 scroll_to 放行
        val refResp = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"scroll_to","target":"doc_1:9"}"""),
        ).jsonObject
        assertTrue(refResp["ok"]!!.jsonPrimitive.boolean, "$refResp")
        assertEquals("doc_1", captured[1]["documentId"]!!.jsonPrimitive.content)
        assertEquals("9", captured[1]["id"]!!.jsonPrimitive.content)

        // 正例 3：带语义 locator 的 scroll_to 放行
        val locResp = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"scroll_to","locator":{"by":"text","value":"提交"}}"""),
        ).jsonObject
        assertTrue(locResp["ok"]!!.jsonPrimitive.boolean, "$locResp")

        // 正例 4：普通无目标 scroll 依然放行
        val plainScroll = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"scroll","direction":"down"}"""),
        ).jsonObject
        assertTrue(plainScroll["ok"]!!.jsonPrimitive.boolean, "$plainScroll")
        assertEquals("scroll", captured[3]["action"]!!.jsonPrimitive.content)
    }

    @Test
    fun `browser eval_js honors caller timeoutMs and defaults cleanly on omitted or non-positive values`() {
        val seenTimeouts = mutableListOf<Long>()
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : StubBrowserBackend() {
                    override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject {
                        seenTimeouts += timeoutMs
                        return buildJsonObject {
                            put("status", "ready")
                            put("result", "true")
                        }
                    }
                }
            },
        )

        // 正例 1：透传合法 timeoutMs 与 timeout_ms
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeoutMs":2500}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeout_ms":4000}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        // 反例/边界：省略、null、0、负数回退默认 15_000ms，超大值钳制至 15_000ms，过小正数下限 500ms
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1"}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeoutMs":null}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeoutMs":0}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeoutMs":999999}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"1","timeoutMs":10}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)

        assertEquals(listOf(2500L, 4000L, 15_000L, 15_000L, 15_000L, 15_000L, 500L), seenTimeouts)
    }

    @Test
    fun `bridge clamps swipe distance and rejects non-http webgrab url`() {
        var seenSwipe: Float? = null
        var webGrabCalled = false
        val bridge = AndroidRustHostBridge(
            deviceProvider = {
                object : DeviceBackend by HeadlessDeviceBackend(HostPlatform.ANDROID) {
                    override suspend fun swipe(direction: String, distance: Float): DeviceOpResult<String> {
                        seenSwipe = distance
                        return DeviceOpResult.Ok("ok")
                    }
                }
            },
            webGrabPageFetcher = { _, _ ->
                webGrabCalled = true
                Result.success("ok")
            },
        )
        val swipeResp = json.parseToJsonElement(
            bridge.dispatch("device", "swipe", """{"direction":"up","distance":99.0}"""),
        ).jsonObject
        assertTrue(swipeResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1.0f, seenSwipe)

        val badUrlResp = json.parseToJsonElement(
            bridge.dispatch("webgrab", "fetch_page", """{"url":"file:///etc/passwd"}"""),
        ).jsonObject
        assertFalse(badUrlResp["ok"]!!.jsonPrimitive.boolean)
        assertFalse(webGrabCalled, "non-http URL must be rejected before invoking pageFetcher")
    }

    @Test
    fun `host_fs allowed_host_roots and workenv env_status report live standard all-files state`() {
        val fakeHostFs = object : AndroidHostFsDelegate {
            override fun defaultWorkspaceDir(): String = "/storage/emulated/0/Mio"
            override fun allowedHostRoots(): List<String> = listOf("/storage/emulated/0")
            override suspend fun browseRoots(workenvId: String) = com.mine.mio.core.model.HostDirectoryRoots(
                defaultPath = "/storage/emulated/0/Mio",
                hostAccessGranted = true,
                roots = emptyList(),
            )
            override suspend fun listDirectories(workenvId: String, path: String, includeFiles: Boolean) =
                com.mine.mio.core.model.HostDirectoryListing(currentPath = path, entries = emptyList())
            override suspend fun createDirectory(workenvId: String, parentPath: String, name: String): String? = null
            override suspend fun resolveDefaultDir(rawPath: String): String? = rawPath
        }
        val bridge = AndroidRustHostBridge(
            hostFsProvider = { fakeHostFs },
            workenvEnvStatusProvider = {
                AndroidWorkEnvStatusResult(
                    privilegeTier = "standard",
                    prootReady = false,
                    allFilesGranted = true,
                    sharedStorageRoot = "/storage/emulated/0",
                )
            },
        )

        val rootsResp = json.parseToJsonElement(
            bridge.dispatch("host_fs", "allowed_host_roots", "{}"),
        ).jsonObject
        assertTrue(rootsResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals(
            listOf("/storage/emulated/0"),
            rootsResp["data"]!!.jsonArray.map { it.jsonPrimitive.content },
        )

        val statusResp = json.parseToJsonElement(
            bridge.dispatch("workenv", "env_status", "{}"),
        ).jsonObject
        assertTrue(statusResp["ok"]!!.jsonPrimitive.boolean)
        val statusData = statusResp["data"]!!.jsonObject
        assertEquals("standard", statusData["privilegeTier"]!!.jsonPrimitive.content)
        assertEquals(false, statusData["prootReady"]!!.jsonPrimitive.boolean)
        assertEquals(true, statusData["allFilesGranted"]!!.jsonPrimitive.boolean)
        assertEquals("/storage/emulated/0", statusData["sharedStorageRoot"]!!.jsonPrimitive.content)

        // fallback 路径：workenvEnvStatusProvider == null 时仅调用一次 allowedHostRoots 且尊重 defaultShellTrackProvider
        var rootQueries = 0
        val countingHostFs = object : AndroidHostFsDelegate by fakeHostFs {
            override fun allowedHostRoots(): List<String> {
                rootQueries++
                return listOf("/storage/emulated/0")
            }
        }
        val fallbackBridge = AndroidRustHostBridge(
            hostFsProvider = { countingHostFs },
            defaultShellTrackProvider = { "adb" },
        )
        val fallbackData = json.parseToJsonElement(
            fallbackBridge.dispatch("workenv", "env_status", "{}"),
        ).jsonObject["data"]!!.jsonObject
        assertEquals(1, rootQueries, "fallback env_status must query allowedHostRoots once")
        assertEquals("adb", fallbackData["privilegeTier"]!!.jsonPrimitive.content)
        assertEquals(true, fallbackData["allFilesGranted"]!!.jsonPrimitive.boolean)
    }
}

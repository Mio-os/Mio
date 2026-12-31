package com.mine.mio.platform.rustcore

import com.mine.mio.core.browser.BrowserBackend
import com.mine.mio.core.browser.BrowserHistoryAction
import com.mine.mio.core.browser.BrowserReadOutcome
import com.mine.mio.core.browser.BrowserReadRequest
import com.mine.mio.core.browser.BrowserResult
import com.mine.mio.core.browser.BrowserTraceCall
import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.device.DeviceOpResult
import com.mine.mio.core.domain.repository.ContainerRuntimeRepository
import com.mine.mio.core.model.ContainerCapability
import com.mine.mio.core.model.ContainerRuntimeStatus
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.model.HostDirectoryEntry
import com.mine.mio.core.model.HostDirectoryListing
import com.mine.mio.core.model.HostDirectoryRoot
import com.mine.mio.core.model.HostDirectoryRoots
import com.mine.mio.core.model.RootfsImageInfo
import java.io.File
import java.util.Base64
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
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AndroidRustHostBridgeTest {
    private val json = Json { ignoreUnknownKeys = true }

    private open class FakeBrowserBackend : BrowserBackend {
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
        override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject = buildJsonObject { put("status", "ok"); put("result", "null") }
        override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject = buildJsonObject {}
        override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject = buildJsonObject {}
    }

    @Test
    fun `container capabilities and browser availability dispatch return structured JSON`() {
        val bridge = AndroidRustHostBridge(
            containerCapsProvider = { listOf("linux_container.proot") },
        )

        val capsResp = json.parseToJsonElement(bridge.dispatch("container", "capabilities", "{}")).jsonObject
        assertTrue(capsResp["ok"]!!.jsonPrimitive.boolean)
        val caps = capsResp["data"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("linux_container.proot"), caps)

        val browserAvail = json.parseToJsonElement(bridge.dispatch("browser", "available", "{}")).jsonObject
        assertTrue(browserAvail["ok"]!!.jsonPrimitive.boolean)
        assertFalse(browserAvail["data"]!!.jsonPrimitive.boolean)

        val devCaps = json.parseToJsonElement(bridge.dispatch("device", "capabilities", "{}")).jsonObject
        assertTrue(devCaps["ok"]!!.jsonPrimitive.boolean)
        assertEquals("Android", devCaps["data"]!!.jsonObject["platformName"]!!.jsonPrimitive.content)
        assertTrue(devCaps["data"]!!.jsonObject["headless"]!!.jsonPrimitive.boolean)

        val unknown = json.parseToJsonElement(bridge.dispatch("unknown", "op", "{}")).jsonObject
        assertFalse(unknown["ok"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun `keystore encrypt_field and decrypt_field delegate to shared field cipher`() {
        val stubCipher = object : AndroidFieldCipher {
            override fun encrypt(plain: String): String = "enc:v1:${plain.reversed()}"
            override fun decrypt(stored: String): String = stored.removePrefix("enc:v1:").reversed()
        }
        val bridge = AndroidRustHostBridge(fieldCipher = stubCipher)

        val encResp = json.parseToJsonElement(
            bridge.dispatch("keystore", "encrypt_field", """{"plain":"sk-shared-key"}"""),
        ).jsonObject
        assertTrue(encResp["ok"]!!.jsonPrimitive.boolean)
        val cipherText = encResp["data"]!!.jsonPrimitive.content
        assertTrue(cipherText.startsWith("enc:v1:"))

        val decResp = json.parseToJsonElement(
            bridge.dispatch("keystore", "decrypt_field", """{"stored":"$cipherText"}"""),
        ).jsonObject
        assertTrue(decResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals("sk-shared-key", decResp["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun `browser eval_js unwraps JSON result cleanly without double escaping and surfaces errors`() {
        val responses = ArrayDeque<JsonObject>(
            listOf(
                // Real BrowserInteractiveOps.evalJs returns status = "ready"
                buildJsonObject { put("status", "ready"); put("result", "true") },
                // JS string '{"ok":true,"selector":"#q"}' -> JSON.stringify(str) == "\"{\\\"ok\\\":true,\\\"selector\\\":\\\"#q\\\"}\""
                buildJsonObject { put("status", "ready"); put("result", "\"{\\\"ok\\\":true,\\\"selector\\\":\\\"#q\\\"}\"") },
                // Legacy/mock status = "ok" still accepted
                buildJsonObject { put("status", "ok"); put("result", "\"\"") },
                // JS error status
                buildJsonObject { put("status", "eval_error"); put("error", "ReferenceError: x is not defined") },
            ),
        )
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : FakeBrowserBackend() {
                    override suspend fun evalJs(sessionId: String, expression: String, timeoutMs: Long): JsonObject =
                        responses.removeFirst()
                }
            },
        )

        val boolResp = json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"true"}""")).jsonObject
        assertTrue(boolResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals("true", boolResp["data"]!!.jsonPrimitive.content)

        val jsonStrResp = json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"JSON.stringify({ok:true})"}""")).jsonObject
        assertTrue(jsonStrResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals("""{"ok":true,"selector":"#q"}""", jsonStrResp["data"]!!.jsonPrimitive.content)

        val emptyResp = json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"''"}""")).jsonObject
        assertTrue(emptyResp["ok"]!!.jsonPrimitive.boolean)
        assertEquals("", emptyResp["data"]!!.jsonPrimitive.content)

        val errResp = json.parseToJsonElement(bridge.dispatch("browser", "eval_js", """{"script":"x"}""")).jsonObject
        assertFalse(errResp["ok"]!!.jsonPrimitive.boolean)
        assertTrue(errResp["error"]!!.jsonPrimitive.content.contains("ReferenceError"))
    }

    @Test
    fun `browser click and fill send browser-use locator protocol and fail loudly on unconfirmed`() {
        val captured = mutableListOf<JsonObject>()
        val statuses = ArrayDeque(listOf("dispatched", "form_value_confirmed", "result_unconfirmed", "needs_visible_page"))
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : FakeBrowserBackend() {
                    override suspend fun act(sessionId: String, command: JsonObject, waitText: String, trace: BrowserTraceCall?): BrowserResult {
                        captured += command
                        return BrowserResult(statuses.removeFirst())
                    }
                }
            },
        )

        val clickOk = json.parseToJsonElement(bridge.dispatch("browser", "click", """{"selector":"#submit"}""")).jsonObject
        assertTrue(clickOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals("act", captured[0]["op"]!!.jsonPrimitive.content)
        assertEquals("click", captured[0]["action"]!!.jsonPrimitive.content)
        assertEquals("css", captured[0]["locator"]!!.jsonObject["by"]!!.jsonPrimitive.content)
        assertEquals("#submit", captured[0]["locator"]!!.jsonObject["value"]!!.jsonPrimitive.content)

        val fillOk = json.parseToJsonElement(bridge.dispatch("browser", "type_text", """{"selector":"#name","text":"Mio"}""")).jsonObject
        assertTrue(fillOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals("act", captured[1]["op"]!!.jsonPrimitive.content)
        assertEquals("fill", captured[1]["action"]!!.jsonPrimitive.content)
        assertEquals("css", captured[1]["locator"]!!.jsonObject["by"]!!.jsonPrimitive.content)
        assertEquals("#name", captured[1]["locator"]!!.jsonObject["value"]!!.jsonPrimitive.content)
        assertEquals("Mio", captured[1]["value"]!!.jsonPrimitive.content)

        val unconfirmed = json.parseToJsonElement(bridge.dispatch("browser", "click", """{"selector":"#ghost"}""")).jsonObject
        assertFalse(unconfirmed["ok"]!!.jsonPrimitive.boolean)
        assertTrue(unconfirmed["error"]!!.jsonPrimitive.content.contains("result_unconfirmed"))

        val hidden = json.parseToJsonElement(bridge.dispatch("browser", "type_text", """{"selector":"#name","text":"x"}""")).jsonObject
        assertFalse(hidden["ok"]!!.jsonPrimitive.boolean)
        assertTrue(hidden["error"]!!.jsonPrimitive.content.contains("reveal=true"))
    }

    @Test
    fun `browser screenshot strips file scheme URI, forwards options, and detects real image ext`(@TempDir tempDir: File) {
        val shotFile = File(tempDir, "webview shot.jpg")
        val jpgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        shotFile.writeBytes(jpgBytes)
        val fileUri = shotFile.toURI().toString() // file:/... with %20
        var seenGrid = false
        var seenNumbers = false
        var seenQuality = 0
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : FakeBrowserBackend() {
                    override suspend fun captureScreenshot(sessionId: String, grid: Boolean, numbers: Boolean, quality: Int): Pair<JsonObject, String?> {
                        seenGrid = grid
                        seenNumbers = numbers
                        seenQuality = quality
                        return buildJsonObject { put("status", "ready") } to fileUri
                    }
                }
            },
        )

        val resp = json.parseToJsonElement(
            bridge.dispatch("browser", "screenshot", """{"grid":true,"numbers":true,"quality":65}"""),
        ).jsonObject
        assertTrue(resp["ok"]!!.jsonPrimitive.boolean, "Screenshot failed: $resp")
        val data = resp["data"]!!.jsonObject
        assertEquals("jpg", data["ext"]!!.jsonPrimitive.content)
        assertEquals(shotFile.absolutePath, data["path"]!!.jsonPrimitive.content)
        val decoded = Base64.getDecoder().decode(data["base64"]!!.jsonPrimitive.content)
        assertArrayEquals(jpgBytes, decoded)
        assertTrue(seenGrid)
        assertTrue(seenNumbers)
        assertEquals(65, seenQuality)
    }

    @Test
    fun `browser snapshot returns outcome text instead of url, tracks real tabId, and bridges handoff and cookies`() {
        var closedTabId: String? = null
        var handoffReason: String? = null
        var readShouldFail = false
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : FakeBrowserBackend() {
                    override suspend fun sessionStart(sessionId: String, rawUrl: String?, desktop: Boolean?, reveal: Boolean): JsonObject =
                        buildJsonObject {
                            put("status", "ready")
                            put("active_tab_id", "tab-2")
                            put("url", rawUrl ?: "about:blank")
                            put("title", "Demo Page")
                        }

                    override suspend fun tabsList(): JsonObject = buildJsonObject {
                        put(
                            "tabs",
                            kotlinx.serialization.json.buildJsonArray {
                                add(buildJsonObject { put("tab_id", "tab-1"); put("active", false); put("url", "https://a.test") })
                                add(buildJsonObject { put("tab_id", "tab-2"); put("active", true); put("url", "https://b.test") })
                            },
                        )
                    }

                    override suspend fun readPageContent(sessionId: String, request: BrowserReadRequest): Pair<String, BrowserReadOutcome> =
                        if (readShouldFail) {
                            "" to BrowserReadOutcome.Fail("needs_foreground", "needs_foreground")
                        } else {
                            "https://b.test" to BrowserReadOutcome.Ok("# Real Markdown Body", 19, false)
                        }

                    override suspend fun tabClose(tabId: String): JsonObject {
                        closedTabId = tabId
                        return buildJsonObject { put("status", "ready") }
                    }

                    override suspend fun handoff(sessionId: String, reason: String, kind: String): JsonObject {
                        handoffReason = "$kind:$reason"
                        return buildJsonObject {
                            put("status", "handoff_requested")
                            put("kind", kind)
                            put("reason", reason)
                            put("visible", true)
                        }
                    }

                    override suspend fun cookies(sessionId: String, action: String, domain: String?): JsonObject =
                        buildJsonObject {
                            put("status", "ready")
                            put("domain", domain ?: "b.test")
                            put("count", 2)
                        }
                }
            },
        )

        val started = json.parseToJsonElement(bridge.dispatch("browser", "start", """{"url":"https://b.test"}""")).jsonObject
        assertTrue(started["ok"]!!.jsonPrimitive.boolean)
        assertEquals("tab-2", started["data"]!!.jsonObject["tabId"]!!.jsonPrimitive.content)

        val snap = json.parseToJsonElement(bridge.dispatch("browser", "snapshot", "{}")).jsonObject
        assertTrue(snap["ok"]!!.jsonPrimitive.boolean)
        assertEquals("# Real Markdown Body", snap["data"]!!.jsonPrimitive.content)

        readShouldFail = true
        val snapErr = json.parseToJsonElement(bridge.dispatch("browser", "snapshot", "{}")).jsonObject
        assertFalse(snapErr["ok"]!!.jsonPrimitive.boolean)
        assertTrue(snapErr["error"]!!.jsonPrimitive.content.contains("needs_foreground"))

        val handoff = json.parseToJsonElement(
            bridge.dispatch("browser", "handoff", """{"reason":"请完成登录","kind":"login"}"""),
        ).jsonObject
        assertTrue(handoff["ok"]!!.jsonPrimitive.boolean)
        assertEquals("login:请完成登录", handoffReason)

        val cookies = json.parseToJsonElement(
            bridge.dispatch("browser", "cookies", """{"action":"list","domain":"b.test"}"""),
        ).jsonObject
        assertTrue(cookies["ok"]!!.jsonPrimitive.boolean)
        assertEquals("b.test", cookies["data"]!!.jsonObject["domain"]!!.jsonPrimitive.content)

        val closeActive = json.parseToJsonElement(bridge.dispatch("browser", "close", """{"tabId":"active"}""")).jsonObject
        assertTrue(closeActive["ok"]!!.jsonPrimitive.boolean)
        assertEquals("tab-2", closedTabId)
    }

    @Test
    fun `container runtime and capability_detail bridge matches ServerProtocol wire format`() {
        val statusFlow = MutableStateFlow<Map<String, ContainerRuntimeStatus>>(
            mapOf("c-live" to ContainerRuntimeStatus.Downloading(45)),
        )
        val failureFlow = MutableStateFlow(mapOf("c-err" to "网络超时"))
        val fakeRepo = object : ContainerRuntimeRepository {
            override val defaultContainerUrl: String = "https://mirror.example/alpine-arm64.tar.gz"
            override val status: Flow<Map<String, ContainerRuntimeStatus>> = statusFlow
            override val installFailures: Flow<Map<String, String>> = failureFlow
            override suspend fun install(containerId: String, url: String): String? = null
            override fun startInstall(containerId: String, url: String): Boolean = true
            override fun clearInstallFailure(containerId: String) {
                failureFlow.value = failureFlow.value - containerId
            }
            override suspend fun reinstall(containerId: String, url: String): String? = null
            override suspend fun uninstall(containerId: String): String? = null
            override suspend fun imageInfo(containerId: String): RootfsImageInfo = RootfsImageInfo(
                imageId = "alpine-3.21",
                displayName = "Alpine 3.21",
                version = "3.21.0",
                abi = "arm64-v8a",
            )
            override fun statusOf(containerId: String): ContainerRuntimeStatus = when (containerId) {
                "c-disk" -> ContainerRuntimeStatus.Installed(
                    RootfsImageInfo("alpine-3.21", "Alpine 3.21", "3.21.0", "arm64-v8a"),
                )
                else -> ContainerRuntimeStatus.NotInstalled
            }
            override fun containerPath(containerId: String): String = "/data/user/0/com.mine.mio/files/containers/$containerId/rootfs"
        }
        val bridge = AndroidRustHostBridge(
            containerRuntimeProvider = { fakeRepo },
            containerCapabilityDetailProvider = {
                ContainerCapability(
                    abi = "arm64-v8a",
                    ripgrep = true,
                    toybox = true,
                    detail = "Android PRoot",
                    proot = true,
                    rootfsStatus = "Alpine 3.21（按容器安装）",
                    osName = "Android",
                    shellName = "/system/bin/sh",
                    supportsContainer = true,
                )
            },
        )

        val avail = json.parseToJsonElement(bridge.dispatch("container", "available", "{}")).jsonObject
        assertTrue(avail["ok"]!!.jsonPrimitive.boolean)
        assertTrue(avail["data"]!!.jsonPrimitive.boolean)

        val cap = json.parseToJsonElement(bridge.dispatch("container", "capability_detail", "{}")).jsonObject
        assertTrue(cap["ok"]!!.jsonPrimitive.boolean)
        assertTrue(cap["data"]!!.jsonObject["supportsContainer"]!!.jsonPrimitive.boolean)
        assertTrue(cap["data"]!!.jsonObject["proot"]!!.jsonPrimitive.boolean)

        val snap = json.parseToJsonElement(
            bridge.dispatch("container", "snapshot", """{"containerIds":["c-live","c-disk","c-new"]}"""),
        ).jsonObject
        assertTrue(snap["ok"]!!.jsonPrimitive.boolean)
        val snapData = snap["data"]!!.jsonObject
        assertEquals("https://mirror.example/alpine-arm64.tar.gz", snapData["defaultContainerUrl"]!!.jsonPrimitive.content)
        val statuses = snapData["statuses"]!!.jsonObject
        assertEquals("downloading", statuses["c-live"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("45", statuses["c-live"]!!.jsonObject["percent"]!!.jsonPrimitive.content)
        assertEquals("installed", statuses["c-disk"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("not_installed", statuses["c-new"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("网络超时", snapData["installFailures"]!!.jsonObject["c-err"]!!.jsonPrimitive.content)

        val clear = json.parseToJsonElement(
            bridge.dispatch("container", "clear_failure", """{"containerId":"c-err"}"""),
        ).jsonObject
        assertTrue(clear["ok"]!!.jsonPrimitive.boolean)
        assertTrue(failureFlow.value.isEmpty())
    }

    @Test
    fun `rootfs_dir host_fs and privileged_exec bridges roundtrip cleanly`() {
        var seenWorkspaceId: String? = null
        var seenContainerId: String? = null
        val fakeHostFs = object : AndroidHostFsDelegate {
            override fun defaultWorkspaceDir(): String = "/storage/emulated/0/Mio"
            override suspend fun browseRoots(workspaceId: String): HostDirectoryRoots {
                seenWorkspaceId = workspaceId
                return HostDirectoryRoots(
                    osName = "Android",
                    defaultPath = "/storage/emulated/0/Mio",
                    roots = listOf(HostDirectoryRoot("android_storage", "手机存储", "/storage/emulated/0")),
                    hostAccessGranted = true,
                )
            }
            override suspend fun listDirectories(workspaceId: String, path: String, includeFiles: Boolean) =
                HostDirectoryListing(
                    currentPath = path,
                    parentPath = "/storage/emulated/0",
                    entries = listOf(HostDirectoryEntry("Demo", "$path/Demo", isDirectory = true)),
                    canCreate = true,
                )
            override suspend fun createDirectory(workspaceId: String, parentPath: String, name: String) =
                "$parentPath/$name"
            override suspend fun resolveDefaultDir(rawPath: String) = "/storage/emulated/0/Mio/$rawPath"
        }
        val bridge = AndroidRustHostBridge(
            rootfsDirProvider = { containerId -> if (containerId == "c-ok") "/data/containers/c-ok/rootfs" else null },
            hostFsProvider = { fakeHostFs },
            privilegedExecProvider = { req ->
                seenContainerId = req.containerId
                PrivilegedExecResult(exitCode = 0, output = "priv:${req.target}:${req.command}", timedOut = false)
            },
        )

        val rootfsOk = json.parseToJsonElement(
            bridge.dispatch("container", "rootfs_dir", """{"containerId":"c-ok"}"""),
        ).jsonObject
        assertTrue(rootfsOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals("/data/containers/c-ok/rootfs", rootfsOk["data"]!!.jsonPrimitive.content)

        val rootfsMiss = json.parseToJsonElement(
            bridge.dispatch("container", "rootfs_dir", """{"containerId":"c-none"}"""),
        ).jsonObject
        assertTrue(rootfsMiss["ok"]!!.jsonPrimitive.boolean)
        assertEquals("null", rootfsMiss["data"].toString())

        val defDir = json.parseToJsonElement(
            bridge.dispatch("host_fs", "default_workspace_dir", "{}"),
        ).jsonObject
        assertEquals("/storage/emulated/0/Mio", defDir["data"]!!.jsonPrimitive.content)

        val roots = json.parseToJsonElement(
            bridge.dispatch("host_fs", "browse_roots", """{"workspaceId":"ws-1"}"""),
        ).jsonObject
        assertEquals("Android", roots["data"]!!.jsonObject["osName"]!!.jsonPrimitive.content)
        assertEquals("ws-1", seenWorkspaceId)

        val priv = json.parseToJsonElement(
            bridge.dispatch(
                "container",
                "privileged_exec",
                """{"target":"adb","containerId":"c-ok","sandboxRoot":"/storage/emulated/0/Mio","cwd":"/storage/emulated/0/Mio","command":"id","timeoutMs":5000}""",
            ),
        ).jsonObject
        assertTrue(priv["ok"]!!.jsonPrimitive.boolean)
        assertEquals("priv:adb:id", priv["data"]!!.jsonObject["output"]!!.jsonPrimitive.content)
        assertEquals("c-ok", seenContainerId)
    }

    @Test
    fun `webgrab google_lens_upload and system wakeup bridges roundtrip cleanly`() {
        var scheduledMs: Long? = -1L
        var lensBytesSize = 0
        val bridge = AndroidRustHostBridge(
            webGrabPageFetcher = { url, format -> Result.success("rendered:$format:$url") },
            googleLensUploader = { bytes ->
                lensBytesSize = bytes.size
                Result.success("lens_ok:${bytes.size}")
            },
            wakeupScheduler = { scheduledMs = it },
        )

        val wgAvail = json.parseToJsonElement(bridge.dispatch("webgrab", "available", "{}")).jsonObject
        assertTrue(wgAvail["data"]!!.jsonPrimitive.boolean)

        val page = json.parseToJsonElement(
            bridge.dispatch("webgrab", "fetch_page", """{"url":"https://spa.test","format":"markdown"}"""),
        ).jsonObject
        assertTrue(page["ok"]!!.jsonPrimitive.boolean)
        assertEquals("rendered:markdown:https://spa.test", page["data"]!!.jsonPrimitive.content)

        val b64 = Base64.getEncoder().encodeToString(byteArrayOf(1, 2, 3, 4, 5))
        val lens = json.parseToJsonElement(
            bridge.dispatch("webgrab", "google_lens_upload", """{"imageBase64":"$b64"}"""),
        ).jsonObject
        assertTrue(lens["ok"]!!.jsonPrimitive.boolean)
        assertEquals(5, lensBytesSize)
        assertEquals("lens_ok:5", lens["data"]!!.jsonPrimitive.content)

        val wakeAvail = json.parseToJsonElement(bridge.dispatch("system", "wakeup_available", "{}")).jsonObject
        assertTrue(wakeAvail["data"]!!.jsonPrimitive.boolean)

        val wake = json.parseToJsonElement(
            bridge.dispatch("system", "schedule_wakeup", """{"nextFireAtMs":1700000000000}"""),
        ).jsonObject
        assertTrue(wake["ok"]!!.jsonPrimitive.boolean)
        assertEquals(1700000000000L, scheduledMs)

        bridge.dispatch("system", "schedule_wakeup", """{"nextFireAtMs":null}""")
        assertEquals(null, scheduledMs)
    }

    @Test
    fun `privileged host_fs and default_shell_track bridges roundtrip cleanly`() {
        var written: ByteArray? = null
        var moved: Pair<String, String>? = null
        var deleted: String? = null
        val bridge = AndroidRustHostBridge(
            defaultShellTrackProvider = { "root" },
            hostFsProvider = {
                object : AndroidHostFsDelegate {
                    override fun defaultWorkspaceDir(): String = "/storage/emulated/0/Mio"
                    override suspend fun browseRoots(workspaceId: String) =
                        com.mine.mio.core.model.HostDirectoryRoots(osName = "Android", roots = emptyList())
                    override suspend fun listDirectories(workspaceId: String, path: String, includeFiles: Boolean) =
                        com.mine.mio.core.model.HostDirectoryListing(currentPath = path, entries = emptyList())
                    override suspend fun createDirectory(workspaceId: String, parentPath: String, name: String): String? = null
                    override suspend fun resolveDefaultDir(rawPath: String): String? = rawPath
                    override fun privilegedIsActive(): Boolean = true
                    override suspend fun privilegedListDir(path: String, maxEntries: Int) =
                        listOf(PrivilegedDirItem("hosts", isDir = false, size = 12))
                    override suspend fun privilegedReadBytes(path: String, maxBytes: Int) =
                        "127.0.0.1".toByteArray() to 9L
                    override suspend fun privilegedWriteBytes(path: String, bytes: ByteArray) { written = bytes }
                    override suspend fun privilegedDelete(path: String): Int { deleted = path; return 1 }
                    override suspend fun privilegedMove(sourcePath: String, destPath: String) { moved = sourcePath to destPath }
                }
            },
        )

        val track = json.parseToJsonElement(bridge.dispatch("container", "default_shell_track", "{}")).jsonObject
        assertEquals("root", track["data"]!!.jsonPrimitive.content)

        val active = json.parseToJsonElement(bridge.dispatch("host_fs", "priv_active", "{}")).jsonObject
        assertTrue(active["data"]!!.jsonPrimitive.boolean)

        val list = json.parseToJsonElement(
            bridge.dispatch("host_fs", "priv_list_dir", """{"path":"/data/adb","maxEntries":20}"""),
        ).jsonObject
        assertEquals("hosts", list["data"]!!.jsonArray[0].jsonObject["name"]!!.jsonPrimitive.content)

        val read = json.parseToJsonElement(
            bridge.dispatch("host_fs", "priv_read_bytes", """{"path":"/data/adb/hosts","maxBytes":1024}"""),
        ).jsonObject
        val decoded = String(Base64.getDecoder().decode(read["data"]!!.jsonObject["bytesBase64"]!!.jsonPrimitive.content))
        assertEquals("127.0.0.1", decoded)

        val b64 = Base64.getEncoder().encodeToString("hello".toByteArray())
        bridge.dispatch("host_fs", "priv_write_bytes", """{"path":"/data/adb/a","bytesBase64":"$b64"}""")
        assertEquals("hello", written?.decodeToString())

        bridge.dispatch("host_fs", "priv_move", """{"source":"/data/adb/a","dest":"/data/adb/b"}""")
        assertEquals("/data/adb/a" to "/data/adb/b", moved)

        bridge.dispatch("host_fs", "priv_delete", """{"path":"/data/adb/b"}""")
        assertEquals("/data/adb/b", deleted)
    }

    @Test
    fun `browser native act, touch, observe, read, wait, status and open load_failed enforce protocol`() {
        val capturedActs = mutableListOf<JsonObject>()
        var pressedKey: String? = null
        var touchCall: Triple<String, Int?, Int?>? = null
        var openShouldFail = true
        val sampleElement = com.mine.mio.core.browser.BrowserElement(
            id = 7,
            kind = "button",
            name = "登录",
            region = "main",
            visibility = "visible",
            disabled = false,
            manual = false,
        )
        val sampleSnap = com.mine.mio.core.browser.BrowserSnapshot(
            documentId = "doc_abc",
            url = "https://example.test/login",
            title = "登录页",
            revision = 1,
            elements = listOf(sampleElement),
        )
        val bridge = AndroidRustHostBridge(
            browserProvider = {
                object : FakeBrowserBackend() {
                    override suspend fun sessionStatus(): JsonObject = buildJsonObject {
                        put("running", true)
                        put("visible", true)
                        put("desktop", false)
                        put("url", "https://example.test/login")
                    }

                    override suspend fun open(
                        sessionId: String,
                        rawUrl: String,
                        newTab: Boolean,
                        desktop: Boolean?,
                        trace: BrowserTraceCall?,
                    ): BrowserResult = if (openShouldFail) {
                        com.mine.mio.core.browser.BrowserLoadFailure("network", -2, "ERR_NAME_NOT_RESOLVED", rawUrl).toResult()
                    } else {
                        BrowserResult("ready", sampleSnap)
                    }

                    override suspend fun observe(
                        sessionId: String,
                        arguments: JsonObject,
                        trace: BrowserTraceCall?,
                    ): BrowserResult = BrowserResult("ready", sampleSnap, text = "欢迎登录")

                    override suspend fun readPageContent(
                        sessionId: String,
                        request: BrowserReadRequest,
                    ): Pair<String, BrowserReadOutcome> =
                        "https://example.test/login" to BrowserReadOutcome.Ok("# Full Body", 11, false)

                    override suspend fun waitFor(
                        sessionId: String,
                        condition: String,
                        value: String,
                        timeoutMs: Long,
                    ): JsonObject = if (value == "NEVER") {
                        buildJsonObject { put("status", "timeout"); put("url", "https://example.test/login") }
                    } else {
                        buildJsonObject { put("status", "condition_met"); put("url", "https://example.test/login") }
                    }

                    override suspend fun act(
                        sessionId: String,
                        command: JsonObject,
                        waitText: String,
                        trace: BrowserTraceCall?,
                    ): BrowserResult {
                        capturedActs += command
                        return if (command["locator"]?.jsonObject?.get("value")?.jsonPrimitive?.content == "不存在") {
                            BrowserResult("locator_not_found", sampleSnap)
                        } else {
                            BrowserResult("navigation_observed", sampleSnap.copy(url = "https://example.test/home"))
                        }
                    }

                    override suspend fun pressKey(sessionId: String, keyName: String): JsonObject {
                        pressedKey = keyName
                        return buildJsonObject { put("status", "dispatched"); put("key", keyName); put("url", "https://example.test/home") }
                    }

                    override suspend fun touch(
                        sessionId: String,
                        action: String,
                        x: Int?,
                        y: Int?,
                        fromX: Int?,
                        fromY: Int?,
                        toX: Int?,
                        toY: Int?,
                        durationMs: Long?,
                    ): JsonObject {
                        touchCall = Triple(action, x, y)
                        return if (x == 999) {
                            buildJsonObject { put("status", "needs_visible_page") }
                        } else {
                            buildJsonObject { put("status", "dispatched"); put("action", action); put("navigated", false) }
                        }
                    }
                }
            },
        )

        // 1. status 透传真实 visible=true
        val st = json.parseToJsonElement(bridge.dispatch("browser", "status", "{}")).jsonObject
        assertTrue(st["data"]!!.jsonObject["visible"]!!.jsonPrimitive.boolean)

        // 2. 反例：open 遇到 load_failed 必红灯报错，绝不伪造成功
        val badOpen = json.parseToJsonElement(bridge.dispatch("browser", "open", """{"url":"https://bad.invalid"}""")).jsonObject
        assertFalse(badOpen["ok"]!!.jsonPrimitive.boolean)
        assertTrue(badOpen["error"]!!.jsonPrimitive.content.contains("ERR_NAME_NOT_RESOLVED"))
        openShouldFail = false
        assertTrue(json.parseToJsonElement(bridge.dispatch("browser", "open", """{"url":"https://example.test/login"}""")).jsonObject["ok"]!!.jsonPrimitive.boolean)

        // 3. observe / read / wait 正反例
        val obs = json.parseToJsonElement(bridge.dispatch("browser", "observe", "{}")).jsonObject
        assertTrue(obs["ok"]!!.jsonPrimitive.boolean)
        assertTrue(obs["data"]!!.jsonPrimitive.content.contains("doc_abc:7"))

        val read = json.parseToJsonElement(bridge.dispatch("browser", "read", """{"format":"markdown"}""")).jsonObject
        assertTrue(read["ok"]!!.jsonPrimitive.boolean)
        assertTrue(read["data"]!!.jsonPrimitive.content.contains("# Full Body"))

        val waitTimeout = json.parseToJsonElement(
            bridge.dispatch("browser", "wait", """{"condition":"text_appear","value":"NEVER","timeoutMs":500}"""),
        ).jsonObject
        assertFalse(waitTimeout["ok"]!!.jsonPrimitive.boolean)
        assertTrue(waitTimeout["error"]!!.jsonPrimitive.content.contains("等待超时"))

        // 4. act 必带 op="act"：支持 target(docId:id)、locator 与 scroll，并在 locator_not_found 时回传可见候选
        val refAct = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"click","target":"doc_abc:7"}"""),
        ).jsonObject
        assertTrue(refAct["ok"]!!.jsonPrimitive.boolean, "$refAct")
        assertEquals("act", capturedActs[0]["op"]!!.jsonPrimitive.content)
        assertEquals("doc_abc", capturedActs[0]["documentId"]!!.jsonPrimitive.content)
        assertEquals(7, capturedActs[0]["id"]!!.jsonPrimitive.content.toInt())
        assertTrue(refAct["data"]!!.jsonPrimitive.content.contains("https://example.test/home"))

        val missAct = json.parseToJsonElement(
            bridge.dispatch("browser", "act", """{"action":"click","locator":{"by":"text","value":"不存在"}}"""),
        ).jsonObject
        assertFalse(missAct["ok"]!!.jsonPrimitive.boolean)
        assertEquals("act", capturedActs[1]["op"]!!.jsonPrimitive.content)
        assertTrue(missAct["error"]!!.jsonPrimitive.content.contains("doc_abc:7"))

        val scrollAct = json.parseToJsonElement(bridge.dispatch("browser", "scroll", """{"deltaY":600}""")).jsonObject
        assertTrue(scrollAct["ok"]!!.jsonPrimitive.boolean)
        assertEquals("act", capturedActs[2]["op"]!!.jsonPrimitive.content)

        // 5. press_key 与 touch 正反例
        val keyOk = json.parseToJsonElement(bridge.dispatch("browser", "act", """{"action":"press_key","value":"Enter"}""")).jsonObject
        assertTrue(keyOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals("Enter", pressedKey)

        val touchOk = json.parseToJsonElement(bridge.dispatch("browser", "touch", """{"action":"tap","x":500,"y":300}""")).jsonObject
        assertTrue(touchOk["ok"]!!.jsonPrimitive.boolean)
        assertEquals(Triple("tap", 500, 300), touchCall)

        val touchHidden = json.parseToJsonElement(bridge.dispatch("browser", "touch", """{"action":"tap","x":999,"y":300}""")).jsonObject
        assertFalse(touchHidden["ok"]!!.jsonPrimitive.boolean)
        assertTrue(touchHidden["error"]!!.jsonPrimitive.content.contains("reveal=true"))
    }

    @Test
    fun `device open_url bridge fails closed on dangerous schemes and forwards valid http urls`() {
        val opened = mutableListOf<String>()
        val fakeDevice = object : StubDeviceBackend(HostPlatform.ANDROID) {
            override suspend fun openUrl(url: String): DeviceOpResult<String> {
                opened += url
                return DeviceOpResult.Ok("已打开：$url")
            }
        }
        val bridge = AndroidRustHostBridge(deviceProvider = { fakeDevice })

        for (bad in listOf(
            "javascript:alert(1)",
            "  JAVASCRIPT:alert(1) ",
            "file:///etc/passwd",
            "data:text/html,<script>alert(1)</script>",
            "vbscript:msgbox(1)",
            "intent://scan",
            "content://com.android.contacts/data",
            "",
            "   ",
        )) {
            val payload = buildJsonObject { put("url", bad) }.toString()
            val resp = json.parseToJsonElement(bridge.dispatch("device", "open_url", payload)).jsonObject
            assertFalse(resp["ok"]!!.jsonPrimitive.boolean, "device/open_url bridge must reject '$bad', got: $resp")
        }
        assertTrue(opened.isEmpty(), "rejected URLs must never reach DeviceBackend.openUrl")

        val okResp = json.parseToJsonElement(
            bridge.dispatch("device", "open_url", """{"url":"  https://example.com/path?q=1  "}"""),
        ).jsonObject
        assertTrue(okResp["ok"]!!.jsonPrimitive.boolean, "$okResp")
        assertEquals(listOf("https://example.com/path?q=1"), opened)
    }

    @Test
    fun `system keepalive_available and update_workload bridges track chronological workload and clamp negatives`() {
        val unconfigured = AndroidRustHostBridge()
        val unavail = json.parseToJsonElement(unconfigured.dispatch("system", "keepalive_available", "{}")).jsonObject
        assertTrue(unavail["ok"]!!.jsonPrimitive.boolean, "$unavail")
        assertFalse(unavail["data"]!!.jsonPrimitive.boolean)

        val noOpUpdate = json.parseToJsonElement(
            unconfigured.dispatch("system", "update_workload", """{"activeTurns":1,"activeSubagents":0,"activeBackgroundJobs":0}"""),
        ).jsonObject
        assertTrue(noOpUpdate["ok"]!!.jsonPrimitive.boolean, "$noOpUpdate")
        assertFalse(noOpUpdate["data"]!!.jsonPrimitive.boolean)

        val timeline = mutableListOf<Triple<Int, Int, Int>>()
        val bridge = AndroidRustHostBridge(
            workloadUpdater = { turns, subagents, bgJobs -> timeline += Triple(turns, subagents, bgJobs) },
        )
        val avail = json.parseToJsonElement(bridge.dispatch("system", "keepalive_available", "{}")).jsonObject
        assertTrue(avail["ok"]!!.jsonPrimitive.boolean)
        assertTrue(avail["data"]!!.jsonPrimitive.boolean)

        for (payload in listOf(
            """{"activeTurns":0,"activeSubagents":0,"activeBackgroundJobs":0}""",
            """{"activeTurns":1,"activeSubagents":2,"activeBackgroundJobs":1}""",
            """{"activeTurns":0,"activeSubagents":1,"activeBackgroundJobs":0}""",
            """{"activeTurns":-3,"activeSubagents":-1}""",
        )) {
            val resp = json.parseToJsonElement(bridge.dispatch("system", "update_workload", payload)).jsonObject
            assertTrue(resp["ok"]!!.jsonPrimitive.boolean, "$resp")
            assertTrue(resp["data"]!!.jsonPrimitive.boolean)
        }
        assertEquals(
            listOf(Triple(0, 0, 0), Triple(1, 2, 1), Triple(0, 1, 0), Triple(0, 0, 0)),
            timeline,
        )
    }
}

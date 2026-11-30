package com.mine.mio.core.browser.cdp

import com.mine.mio.core.browser.intValue
import com.mine.mio.core.browser.string
import com.mine.mio.core.tools.local.google.GooglePlatformDeps
import com.mine.mio.core.tools.local.google.GoogleScript
import com.mine.mio.core.tools.local.google.GoogleUrl
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebGrabScript
import com.mine.mio.core.tools.local.webgrab.WebPageFetcher
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Windows / Linux 端 Google 工具平台适配（实现 `GooglePlatformDeps`）：
 * - 搜索/新闻/图搜/URL 识图复用 `CdpWebPageFetcher`；
 * - 经 CDP `Network.setCookie` 预植 `.google.com` 的 `SOCS` 同意 Cookie；
 * - 本地图 Lens 识图优先走 CDP 原生 `DOM.setFileInputFiles` 注入临时图片文件，找不到入口时自动点击相机按钮并兼容 JS `DataTransfer` 回退。
 */
class CdpGooglePlatformDeps(
    private val processManager: CdpBrowserProcessManager,
    private val fetcherInstance: CdpWebPageFetcher,
    private val tempDir: File,
) : GooglePlatformDeps {

    override fun fetcher(): WebPageFetcher = fetcherInstance

    override suspend fun plantConsentCookie() {
        val conn = runCatching { processManager.ensureConnected() }.getOrNull() ?: return
        runCatching {
            conn.send(
                "Storage.setCookies",
                buildJsonObject {
                    put("cookies", buildJsonArray {
                        add(buildJsonObject {
                            put("name", GooglePlatformDeps.SOCS_COOKIE_NAME)
                            put("value", GooglePlatformDeps.SOCS_COOKIE_VALUE)
                            put("domain", ".google.com")
                            put("path", "/")
                            put("secure", true)
                        })
                    })
                },
                timeoutMs = 3_000L,
            )
        }
    }

    override suspend fun uploadLensImage(imageBytes: ByteArray): GrabOutcome = CdpWebPageFetcher.SHARED_GATE.withLock {
        val conn = try {
            processManager.ensureConnected()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            return@withLock GrabOutcome.Fail("浏览器引擎不可用：${e.message ?: e.javaClass.simpleName}")
        }

        val tmpFile = withContext(Dispatchers.IO) {
            tempDir.mkdirs()
            File(tempDir, "lens_${System.currentTimeMillis()}.jpg").apply { writeBytes(imageBytes) }
        }
        var targetId: String? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val created = conn.send("Target.createTarget", buildJsonObject { put("url", "about:blank") })
            targetId = created.string("targetId") ?: return@withLock GrabOutcome.Fail("无法创建 Lens 上传页")
            val attached = conn.send(
                "Target.attachToTarget",
                buildJsonObject { put("targetId", targetId); put("flatten", true) },
            )
            val sid = attached.string("sessionId") ?: return@withLock GrabOutcome.Fail("无法附着 Lens 上传页")
            conn.send("Page.enable", sessionId = sid)
            conn.send("Runtime.enable", sessionId = sid)
            conn.send("DOM.enable", sessionId = sid)

            val loadTick = MutableStateFlow(0)
            val job = scope.launch {
                conn.events.collect { ev ->
                    if (ev.sessionId == sid && ev.method == "Page.loadEventFired") {
                        loadTick.value++
                    }
                }
            }
            try {
                conn.send("Page.navigate", buildJsonObject { put("url", GoogleUrl.LENS_HOME_URL) }, sessionId = sid)
                val homeLoaded = withTimeoutOrNull(20_000L) { loadTick.first { it >= 1 } } != null
                if (!homeLoaded) return@withLock GrabOutcome.Fail("Lens 首页加载超时，请稍后重试或改用公网图片 URL")

                CdpWebPageFetcher.evalIgnore(conn, sid, GoogleScript.consentDismiss())
                CdpWebPageFetcher.evalIgnore(conn, sid, WebGrabScript.forceVisible())
                delay(600L)

                val beforeUploadTick = loadTick.value
                val uploaded = tryCdpFileInput(conn, sid, tmpFile) ||
                    tryClickCameraThenFileInput(conn, sid, tmpFile) ||
                    tryDataTransferFallback(conn, sid, imageBytes)
                if (!uploaded) {
                    return@withLock GrabOutcome.Fail("Lens 上传入口未找到（页面改版或区域版式不同），建议配置 R2 或改用公网图片 URL")
                }

                // 等待结果页导航或 URL 变为 lens.google.com / search
                val deadline = System.currentTimeMillis() + 25_000L
                while (System.currentTimeMillis() < deadline) {
                    val liveUrl = CdpWebPageFetcher.evalString(conn, sid, "location.href", timeoutMs = 2_000L).orEmpty()
                    if (loadTick.value > beforeUploadTick || liveUrl.contains("lens.google.com") || liveUrl.contains("/search?")) {
                        break
                    }
                    delay(300L)
                }
                delay(1_200L)

                val len = CdpWebPageFetcher.evalLong(conn, sid, GoogleScript.lens(), timeoutMs = 10_000L)
                val text = if (len > 0L) {
                    val cap = len.coerceAtMost(CdpWebPageFetcher.MAX_OUTPUT_CHARS.toLong()).toInt()
                    CdpWebPageFetcher.evalString(conn, sid, WebGrabScript.chunk(0, cap), timeoutMs = 10_000L).orEmpty()
                } else ""
                CdpWebPageFetcher.evalIgnore(conn, sid, WebGrabScript.release())
                val finalUrl = CdpWebPageFetcher.evalString(conn, sid, "location.href", timeoutMs = 2_000L)
                    .orEmpty().ifBlank { GoogleUrl.LENS_HOME_URL }
                GrabOutcome.Ok(text, finalUrl, false)
            } finally {
                job.cancel()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            GrabOutcome.Fail("Lens 上传异常：${e.message ?: e.javaClass.simpleName}")
        } finally {
            scope.cancel()
            runCatching { tmpFile.delete() }
            if (targetId != null) {
                runCatching {
                    conn.send("Target.closeTarget", buildJsonObject { put("targetId", targetId) }, timeoutMs = 2_000L)
                }
            }
        }
    }

    private suspend fun tryCdpFileInput(conn: CdpConnection, sid: String, file: File): Boolean = runCatching {
        val doc = conn.send("DOM.getDocument", buildJsonObject { put("depth", -1); put("pierce", true) }, sessionId = sid)
        val rootId = (doc["root"] as? JsonObject)?.intValue("nodeId") ?: return false
        val queried = conn.send(
            "DOM.querySelector",
            buildJsonObject { put("nodeId", rootId); put("selector", "input[type='file']") },
            sessionId = sid,
        )
        val nodeId = queried.intValue("nodeId") ?: 0
        if (nodeId <= 0) return false
        conn.send(
            "DOM.setFileInputFiles",
            buildJsonObject {
                put("nodeId", nodeId)
                put("files", buildJsonArray { add(JsonPrimitive(file.absolutePath)) })
            },
            sessionId = sid,
        )
        true
    }.getOrDefault(false)

    private suspend fun tryClickCameraThenFileInput(conn: CdpConnection, sid: String, file: File): Boolean {
        CdpWebPageFetcher.evalIgnore(conn, sid, GoogleScript.lensCameraClick())
        delay(1_200L)
        return tryCdpFileInput(conn, sid, file)
    }

    private suspend fun tryDataTransferFallback(conn: CdpConnection, sid: String, imageBytes: ByteArray): Boolean {
        val b64 = Base64.getEncoder().encodeToString(imageBytes)
        var i = 0
        while (i < b64.length) {
            val end = minOf(i + 64_000, b64.length)
            CdpWebPageFetcher.evalIgnore(conn, sid, GoogleScript.lensUploadChunk(b64.substring(i, end)))
            i = end
        }
        val marker = CdpWebPageFetcher.evalString(conn, sid, GoogleScript.lensUploadDispatch(), timeoutMs = 8_000L)
        return marker?.trim() == "OK"
    }
}

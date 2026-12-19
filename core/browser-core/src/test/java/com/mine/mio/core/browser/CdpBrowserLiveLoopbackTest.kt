package com.mine.mio.core.browser

import com.mine.mio.core.browser.cdp.CdpBrowserBackend
import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.browser.cdp.CdpWebPageFetcher
import com.mine.mio.core.browser.cdp.ManagedChromiumRuntime
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.urlContentTools
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.nio.file.Files
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * 本机真实无头 Chromium CDP 回环端到端测试：
 * 启动本地 HttpServer（含表单、跳转、表格、动态 JS SPA 渲染与 Cookie），零桌面 UI 干扰。
 * 若宿主机未安装系统 Chrome/Edge/Chromium 则自动跳过。
 */
class CdpBrowserLiveLoopbackTest {

    @Test
    fun `live headless CDP runs browser_open, observe, act, read, screenshot, eval, cookies, tabs, and SPA url_content`() = runBlocking {
        val tempDir = Files.createTempDirectory("mio-cdp-live-").toFile()
        val platform = HostPlatform.detectJvm()
        val runtime = ManagedChromiumRuntime(
            runtimeDir = File(tempDir, "runtime"),
            platform = platform,
            autoProvision = false,
        )
        assumeTrue(runtime.findImmediateBinary() != null, "宿主机未检测到系统 Chrome/Edge/Chromium，跳过回环实测")

        val http = startFixtureServer()
        val baseUrl = "http://127.0.0.1:${http.address.port}"
        val okHttp = OkHttpClient()
        val manager = CdpBrowserProcessManager(runtime, File(tempDir, "profile"), okHttp, platform)
        val backend = CdpBrowserBackend(platform, manager, File(tempDir, "shots"))
        val tools = browserTools(backend).associateBy { it.definition.name }
        val urlContent = urlContentTools { CdpWebPageFetcher(manager) }.single()

        suspend fun callTool(tool: com.mine.mio.core.domain.tool.Tool, args: kotlinx.serialization.json.JsonObject) =
            tool.invoke(args, ToolCallContext(tool = tool, name = tool.definition.name, arguments = args, sessionId = "s1"))

        try {
            // 1. browser_open
            val openTool = tools.getValue("browser_open")
            val openRes = callTool(openTool, buildJsonObject { put("url", "$baseUrl/home"); put("trace_history", true) })
            assertFalse(openRes.isError, openRes.text)
            val openJson = Json.parseToJsonElement(openRes.text).jsonObject
            assertEquals("ready", openJson.string("status"))
            assertTrue(openJson["elements"]!!.jsonArray.isNotEmpty(), "应采集到可交互控件：${openRes.text}")

            // 2. browser_observe（含原生表格）
            val obsTool = tools.getValue("browser_observe")
            val obsRes = callTool(obsTool, buildJsonObject {})
            assertFalse(obsRes.isError, obsRes.text)
            val obsJson = Json.parseToJsonElement(obsRes.text).jsonObject
            assertEquals(1, obsJson.intValue("table_count"))

            // 3. browser_act：Playwright locator 填写输入框 + 点击提交按钮
            val actTool = tools.getValue("browser_act")
            val fillRes = callTool(
                actTool,
                buildJsonObject {
                    put("action", "fill")
                    putJsonObject("locator") { put("by", "placeholder"); put("value", "Search item") }
                    put("value", "MioAgent")
                },
            )
            assertFalse(fillRes.isError, fillRes.text)

            val clickRes = callTool(
                actTool,
                buildJsonObject {
                    put("action", "click")
                    putJsonObject("locator") { put("by", "text"); put("value", "Go Next") }
                    put("trace_history", true)
                },
            )
            assertFalse(clickRes.isError, clickRes.text)
            assertTrue(clickRes.text.contains("/next"), "点击链接应跳转到 /next：${clickRes.text}")

            // 4. browser_act(back) + trace_history
            val backRes = callTool(actTool, buildJsonObject { put("action", "back") })
            assertFalse(backRes.isError, backRes.text)
            assertTrue(backRes.text.contains("/home"), "后退应回到 /home：${backRes.text}")

            // 5. browser_read（Markdown + 正则筛选）
            val readTool = tools.getValue("browser_read")
            val readRes = callTool(readTool, buildJsonObject { put("format", "markdown"); put("script", "/苏州仓/") })
            assertFalse(readRes.isError, readRes.text)
            assertTrue(readRes.text.contains("苏州仓"))

            // 6. browser_screenshot(grid=true)
            val shotTool = tools.getValue("browser_screenshot")
            val shotRes = callTool(shotTool, buildJsonObject { put("grid", true) })
            assertFalse(shotRes.isError, shotRes.text)
            assertEquals(1, shotRes.modelImages.size)
            assertTrue(File(shotRes.modelImages.single().removePrefix("file://")).isFile)

            // 7. browser_eval（Promise）
            val evalTool = tools.getValue("browser_eval")
            val evalRes = callTool(evalTool, buildJsonObject { put("expression", "Promise.resolve({ ok: true, sum: 20 + 22 })") })
            assertFalse(evalRes.isError, evalRes.text)
            assertTrue(evalRes.text.contains("42"))

            // 8. browser_cookies（list + clear_domain）
            val cookieTool = tools.getValue("browser_cookies")
            val listCookies = callTool(cookieTool, buildJsonObject { put("action", "list") })
            assertFalse(listCookies.isError, listCookies.text)
            assertTrue(listCookies.text.contains("mio_test_token"))

            // 9. browser_tabs（new + list）
            val tabsTool = tools.getValue("browser_tabs")
            val newTabRes = callTool(tabsTool, buildJsonObject { put("action", "new"); put("url", "$baseUrl/spa") })
            assertFalse(newTabRes.isError, newTabRes.text)
            val listTabs = callTool(tabsTool, buildJsonObject { put("action", "list") })
            assertEquals(2, Json.parseToJsonElement(listTabs.text).jsonObject.intValue("tab_count"))

            // 10. CdpWebPageFetcher 离屏抓取动态 JS 渲染的 SPA；同时验证 url_content SSRF 守卫拒绝回环地址
            val cdpFetcher = CdpWebPageFetcher(manager)
            val cdpOutcome = cdpFetcher.fetch("$baseUrl/spa", GrabFormat.TEXT)
            assertTrue(cdpOutcome is GrabOutcome.Ok, "CDP 应抓到回环 SPA 页面：$cdpOutcome")
            val spaText = (cdpOutcome as GrabOutcome.Ok).text
            assertTrue(spaText.contains("SPA_HYDRATED_CONTENT_9527"), "应抓到 JS 渲染后内容：$spaText")
            val ssrfBlocked = callTool(urlContent, buildJsonObject { put("url", "$baseUrl/spa"); put("format", "text") })
            assertTrue(ssrfBlocked.isError, "url_content 必须拦截 127.0.0.1 回环 SSRF：${ssrfBlocked.text}")

            // 11. browser_handoff（无头提示）
            val handoffTool = tools.getValue("browser_handoff")
            val handoffRes = callTool(handoffTool, buildJsonObject { put("reason", "需要登录"); put("kind", "login") })
            assertFalse(handoffRes.isError, handoffRes.text)
            assertTrue(handoffRes.text.contains("\"headless\":true"))

            // 12. browser_session(close) 释放进程且保留 profile
            val sessionTool = tools.getValue("browser_session")
            val closeRes = callTool(sessionTool, buildJsonObject { put("action", "close") })
            assertFalse(closeRes.isError, closeRes.text)
            assertFalse(manager.isRunning)
        } finally {
            manager.close()
            http.stop(0)
            okHttp.dispatcher.executorService.shutdown()
            okHttp.connectionPool.evictAll()
            runCatching { tempDir.deleteRecursively() }
        }
    }

    private fun startFixtureServer(): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/home") { ex ->
            val html = """
                <!doctype html><html><head><meta charset="utf-8"><title>Mio Home</title></head><body>
                <main>
                  <h1>仓库总览</h1>
                  <input type="text" placeholder="Search item" />
                  <a href="/next">Go Next</a>
                  <table><caption>库存表</caption><tr><th>仓库</th><th>数量</th></tr><tr><td>苏州仓</td><td>17</td></tr></table>
                </main>
                </body></html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.responseHeaders.add("Set-Cookie", "mio_test_token=secret123456; Path=/")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        createContext("/next") { ex ->
            val html = "<!doctype html><html><head><title>Next Page</title></head><body><main><h1>Next Arrived</h1></main></body></html>"
                .toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        createContext("/spa") { ex ->
            val html = """
                <!doctype html><html><head><meta charset="utf-8"><title>SPA</title></head><body>
                <div id="app"></div>
                <script>setTimeout(function(){ document.getElementById('app').innerHTML = '<article><h2>SPA_HYDRATED_CONTENT_9527</h2><p>Dynamic body rendered by JS.</p></article>'; }, 80);</script>
                </body></html>
            """.trimIndent().toByteArray(StandardCharsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        start()
    }
}

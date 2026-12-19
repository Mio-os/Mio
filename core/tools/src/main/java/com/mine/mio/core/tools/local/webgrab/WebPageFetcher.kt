package com.mine.mio.core.tools.local.webgrab

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 抓取结果：成功给正文文本，失败给可读原因（工具层铁律：绝不向 dispatcher 抛异常）。
sealed interface GrabOutcome {
    data class Ok(val text: String, val finalUrl: String, val truncated: Boolean) : GrabOutcome
    data class Fail(val message: String) : GrabOutcome
}

// 跨平台网页抓取端口：Android 由 core:tools-android 的 WebGrabEngine（无界面 WebView）实现，
// 纯 JVM / 服务端由本模块的 HttpWebPageFetcher（OkHttp + Jsoup）实现。
interface WebPageFetcher {
    suspend fun fetch(url: String, format: GrabFormat): GrabOutcome
}

// 网页抓取工具组（url_content）：只提供「进 URL → 抓正文 → 清洗成指定格式」，不封装搜索。
// 四参：url（必填）、format（markdown/html/text）、slice（截取）、script（行区间/正则筛选）。
private class UrlContentTool(
    private val fetcher: () -> WebPageFetcher,
) : Tool {

    override val definition = ToolDefinition(
        name = "url_content",
        description = "读取已知具体 URL 的网页正文（返回 Markdown/HTML/纯文本，支持截取与筛选）。只做单页抓取；找网址或查资料请先用搜索工具。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "url",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "要抓取的网址（可省略 https://）")
                        },
                    )
                    put(
                        "format",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "返回格式，默认 markdown")
                            put("enum", buildJsonArray { add("markdown"); add("html"); add("text") })
                        },
                    )
                    put(
                        "slice",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "截取范围：2000 = 从头取 2000 字符；1000-3000 = 区间。省略 = 全文")
                        },
                    )
                    put(
                        "script",
                        buildJsonObject {
                            put("type", "string")
                            put(
                                "description",
                                "对截取后的文本再做筛选：line:10-20 取行区间；/正则/ 或 regex:正则 取匹配",
                            )
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("url") })
        },
        source = ToolSource.LOCAL,
        group = WEBGRAB_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val rawUrl = jsonStr(arguments["url"])
        if (rawUrl.isBlank()) return fail("未提供 url")
        val url = WebGrabUrl.normalize(rawUrl) ?: return fail("url 只接受 http/https：$rawUrl")
        val ssrfReason = withContext(Dispatchers.IO) { WebGrabSsrfGuard.checkUrl(url) }
        if (ssrfReason != null) return fail(ssrfReason)

        val format = GrabFormat.parse(jsonStr(arguments["format"]))
            ?: return fail("format 只支持 markdown / html / text，收到：${jsonStr(arguments["format"])}")

        // 参数写错先于网络请求报出来，不必白抓一次
        val slice = try {
            WebGrabFilter.parseSlice(jsonStr(arguments["slice"]))
        } catch (e: IllegalArgumentException) {
            return fail(e.message ?: "slice 参数非法")
        }
        val script = jsonStr(arguments["script"]).ifBlank { null }

        return when (val outcome = fetcher().fetch(url, format)) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> withContext(Dispatchers.Default) {
                when (
                    val composed = WebGrabComposer.compose(
                        raw = outcome.text,
                        format = format,
                        slice = slice,
                        script = script,
                        finalUrl = outcome.finalUrl,
                        truncated = outcome.truncated,
                    )
                ) {
                    is WebGrabComposer.Result.Ok -> ToolResultContent(composed.text)
                    is WebGrabComposer.Result.Fail -> fail(composed.reason)
                }
            }
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)
}

private fun jsonStr(json: JsonElement?, default: String = ""): String =
    runCatching { json?.jsonPrimitive?.contentOrNull }.getOrNull() ?: default

// 公共工具装配入口：注入不同 WebPageFetcher 即可得到 Android WebView 版或纯 JVM HTTP 版 url_content。
fun urlContentTools(fetcher: () -> WebPageFetcher): List<Tool> = listOf(UrlContentTool(fetcher))

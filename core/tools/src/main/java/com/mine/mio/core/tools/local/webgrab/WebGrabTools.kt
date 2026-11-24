package com.mine.mio.core.tools.local.webgrab

import android.content.Context
import com.mine.mio.core.domain.tool.WEBGRAB_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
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
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

// 网页抓取工具组（url_content）：只提供「进 URL → 执行页面 JS → 清洗成指定格式」，不封装搜索。
// 四参：url（必填）、format（markdown/html/text）、slice（截取）、script（行区间/正则筛选）。
private class UrlContentTool(
    private val engine: () -> WebGrabEngine,
) : Tool {

    override val definition = ToolDefinition(
        name = "url_content",
        description = "抓取网页内容并清洗成 Markdown/HTML/纯文本，支持执行页面 JS 后的结果。" +
            "不做搜索：需要搜索时请自行拼好搜索引擎的 URL（如 https://www.google.com/search?q=关键词）再传进来。",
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
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent {
        val rawUrl = jsonStr(arguments["url"])
        if (rawUrl.isBlank()) return fail("未提供 url")
        val url = WebGrabUrl.normalize(rawUrl) ?: return fail("url 只接受 http/https：$rawUrl")

        val format = GrabFormat.parse(jsonStr(arguments["format"]))
            ?: return fail("format 只支持 markdown / html / text，收到：${jsonStr(arguments["format"])}")

        // 参数写错先于网络请求报出来，不必白抓一次
        val slice = try {
            WebGrabFilter.parseSlice(jsonStr(arguments["slice"]))
        } catch (e: IllegalArgumentException) {
            return fail(e.message ?: "slice 参数非法")
        }
        val script = jsonStr(arguments["script"]).ifBlank { null }

        return when (val outcome = engine().grab(url, format)) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> withContext(Dispatchers.Default) {
                // 组装是纯 Kotlin 的 CPU 活，扔 Default，别占主线程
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

// 网页抓取工具组 id（存进 Assistant.localTools，勾选后该组工具全部可用）。

// turndown.js 只读一次；失败不炸——Markdown 档退回可读错误，其余两档不受影响。
private val turndownCache = AtomicReference<String?>(null)

private fun loadTurndown(context: Context): String {
    turndownCache.get()?.let { return it }
    val text = try {
        context.assets.open(TURNDOWN_ASSET).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    } catch (e: Throwable) {
        MineLog.e(TAG, "读取 $TURNDOWN_ASSET 失败", e)
        ""
    }
    turndownCache.set(text)
    return text
}

private const val TURNDOWN_ASSET = "turndown.js"
private const val TAG = "WebGrab"

// 网页抓取工具组装配：context 由 app DI 注入（读 assets + 建 WebView 都要它）。
// 单工具、单实例、单串行闸（并发抓取只会互抢渲染进程内存）。
fun webGrabTools(context: Context): List<Tool> {
    val appContext = context.applicationContext
    val engine = lazy { WebGrabEngine(appContext, loadTurndown(appContext)) }
    return listOf(UrlContentTool { engine.value })
}

package com.mine.minechat.core.tools.local.webgrab

import android.content.Context
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * 网页抓取工具组（组 id = [WEBGRAB_TOOL_ID]）：**只提供取网页的框架，不封装搜索**。
 *
 * 设计拍板（用户原话）：「不封装 search 让用户自己去写提示词，要搜索的内容也让他自己去写」——
 * 所以本工具不做任何引擎适配、不内置关键词拼装、不认识 `google.com/search`；
 * 搜索一律由模型自己拼 URL 传进来，本工具只负责「进 URL → 执行页面 JS → 清洗成指定格式」。
 *
 * 四个参数（顺序即契约）：
 *  1. `url`（必填）：要抓的地址，无协议时自动补 `https://`；
 *  2. `format`（可选）：`markdown`（默认，正文清洗）/ `html`（整页源码，不清洗）/ `text`（纯文本）；
 *  3. `slice`（可选）：截取范围，`2000` = 从头取 2000 字符，`1000-3000` = 区间；
 *  4. `script`（可选）：对**截取后**的文本再做一道筛选，`line:10-20` 取行区间，
 *     `/正则/` 或 `regex:正则` 取正则匹配（有捕获组取第 1 组）。
 *
 * 处理顺序即参数语义顺序：抓 → 定格式 → 截取 → 脚本筛选。
 */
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

    override suspend fun invoke(arguments: JsonObject): ToolResultContent {
        val rawUrl = jsonStr(arguments["url"])
        if (rawUrl.isBlank()) return fail("未提供 url")
        val url = WebGrabUrl.normalize(rawUrl) ?: return fail("url 只接受 http/https：$rawUrl")

        val format = GrabFormat.parse(jsonStr(arguments["format"]))
            ?: return fail("format 只支持 markdown / html / text，收到：${jsonStr(arguments["format"])}")

        // 参数本身写错属于用户/模型的可修正错误，先于网络请求报出来，不必白抓一次
        val slice = try {
            WebGrabFilter.parseSlice(jsonStr(arguments["slice"]))
        } catch (e: IllegalArgumentException) {
            return fail(e.message ?: "slice 参数非法")
        }
        val script = jsonStr(arguments["script"]).ifBlank { null }

        return when (val outcome = engine().grab(url, format)) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> withContext(Dispatchers.Default) {
                // 组装（排版修正/截取/脚本）是纯 Kotlin 的 CPU 活，扔 Default，别占主线程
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
    runCatching { json?.jsonPrimitive?.content }.getOrNull() ?: default

/** 网页抓取工具组 id（存进 Assistant.localTools，勾选后该组工具全部可用）。 */
const val WEBGRAB_TOOL_ID = "webgrab"

/** turndown.js 只读一次（26KB），失败不炸——Markdown 档会退回可读错误，其余两档不受影响。 */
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

/**
 * 网页抓取工具组装配：[context] 由 app DI 注入（读 assets + 建 WebView 都要它）。
 *
 * 只暴露一个 [UrlContentTool]——**不做 search**，模型自己拼搜索引擎 URL 传进来即可。
 * 单工具、单实例、单串行闸：并发抓取只会互抢渲染进程内存（见 [WebGrabEngine]）。
 */
fun webGrabTools(context: Context): List<Tool> {
    val appContext = context.applicationContext
    val engine = lazy { WebGrabEngine(appContext, loadTurndown(appContext)) }
    return listOf(UrlContentTool { engine.value })
}

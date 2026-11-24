package com.mine.mio.core.tools.local.google

import android.content.Context
import android.webkit.CookieManager
import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.tools.local.webgrab.GrabFormat
import com.mine.mio.core.tools.local.webgrab.GrabOutcome
import com.mine.mio.core.tools.local.webgrab.WebGrabEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

// 谷歌工具组共用流程：结果缓存 TTL → 同域冷却 → SOCS 预植 → WebView 抓取 → 风控识别 →
// 结构化格式化 → 回缓存。工具层铁律：绝不向 dispatcher 抛异常，失败一律 ❌ 可读文本。
internal class GoogleGrabber(
    private val engine: () -> WebGrabEngine,
    private val cache: GoogleCache,
) {

    // 结构化抓取：format 返回 null = 页面在但没抽到结构化结果（走兜底文案，不缓存不算错）。
    suspend fun grabStructured(
        cacheKey: String,
        url: String,
        produceJs: String,
        format: (json: String) -> String?,
    ): ToolResultContent {
        val now = System.currentTimeMillis()
        cache.get(cacheKey, now)?.let { return ToolResultContent(it.text + CACHE_NOTE) }

        val wait = cache.cooldownRemaining(now)
        if (wait > 0) delay(wait)
        plantConsentCookie()
        cache.markGrab(System.currentTimeMillis())

        return when (val outcome = engine().grab(url, GrabFormat.Custom(produceJs))) {
            is GrabOutcome.Fail -> fail(outcome.message)
            is GrabOutcome.Ok -> {
                GoogleJson.blockedMessage(outcome.finalUrl, outcome.text)?.let { return fail(it) }
                val formatted = format(outcome.text)
                if (formatted == null) {
                    ToolResultContent(GoogleJson.fallbackText(GoogleJson.rawOf(outcome.text)))
                } else {
                    cache.put(cacheKey, formatted, System.currentTimeMillis())
                    ToolResultContent(formatted)
                }
            }
        }
    }

    // SOCS 同意 cookie 预植：跳过谷歌 consent 页的主防线（按钮点击兜底在 Lens 会话里）。
    // 占位值 = 业界通行「已同意」形态；若真机仍见同意页，T0 取证时用真机 consent 流程产出值替换。
    private suspend fun plantConsentCookie() {
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                CookieManager.getInstance().setCookie("https://google.com/", SOCS_COOKIE)
            }
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)

    companion object {
        // 「已同意隐私」SOCS cookie（域 .google.com 全系生效）。
        private const val SOCS_COOKIE =
            "SOCS=CAISHAgBEhJnd3NfMjAyMzA4MTAtMDMtMDAtcHJpdmFjeS5wcm9maWxlX2Nvb2tpZV9leGFtcHRlZBqCAkNvbnNlbnRfQ29va2llEiABSgEZAioAAhgAYgAAigAAWAAqAGIAAJIAAJAAaIAA; Path=/; Domain=.google.com; Secure"

        const val CACHE_NOTE = "\n\n（缓存命中，10 分钟内的相同查询）"
    }
}

// 入参读取助手（JsonObject → 基本类型，缺失/JsonNull/类型不符回默认值）。
internal fun jsonStr(json: JsonElement?, default: String = ""): String =
    runCatching { json?.jsonPrimitive?.contentOrNull }.getOrNull() ?: default

internal fun jsonInt(json: JsonElement?, default: Int): Int =
    runCatching { json?.jsonPrimitive?.contentOrNull?.toIntOrNull() }.getOrNull() ?: default

// 谷歌工具组装配：与 url_content 同一把共享串行闸（WebGrabEngine.SHARED_GATE），
// Custom 档复用同一条判稳/分块读回链路；turndownJs 由 webgrab 侧自持，本组不用 Markdown 档。
fun googleTools(context: Context, bases: List<File>): List<Tool> {
    val appContext = context.applicationContext
    val engine = lazy { WebGrabEngine(appContext, "") }
    val cache = GoogleCache()
    val grabber = GoogleGrabber({ engine.value }, cache)
    return listOf(
        GoogleSearchTool(grabber),
        GoogleNewsTool(grabber),
        GoogleImagesTool(grabber),
        GoogleLensTool(appContext, grabber, bases),
    )
}

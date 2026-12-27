package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.tool.HANIME_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.tools.util.executeCancellable
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

// Hanime1 本地工具组：搜索 + 详情两个子工具，OkHttp 抓 HTML、jsoup 解析，返回纯文本供 LLM 汇总。
// Cookie 走工具级配置（ToolSettingsRepository），invoke 时现读、改完即生效。

// Hanime1 本地工具组 id（存进 Assistant.localTools，勾选后其 search/details 两子工具全部可用）。

private const val SEARCH_URL = "$HANIME_BASE_URL/search"

private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/151.0.0.0 Safari/537.36"

// 筛选枚举（「全部」= 传空串，不进 enum）
private val GENRE_OPTIONS = listOf("裏番", "泡麵番", "Motion Anime", "3DCG", "2.5D", "2D動畫", "AI生成", "MMD", "Cosplay")
private val SORT_OPTIONS = listOf("最新上市", "最新上傳", "本日排行", "本週排行", "本月排行", "觀看次數", "讚好比例", "時長最長", "他們在看")
private val DURATION_OPTIONS = listOf("1 分鐘 +", "5 分鐘 +", "10 分鐘 +", "20 分鐘 +", "30 分鐘 +", "60 分鐘 +", "0 - 10 分鐘", "0 - 20 分鐘")

// 抓取结果：成功给 HTML，失败给可读原因（工具层铁律：绝不向 dispatcher 抛异常）。
private sealed interface Fetch {
    data class Ok(val html: String) : Fetch
    data class Fail(val message: String) : Fetch
}

private const val MAX_HANIME_BODY_BYTES = 4 * 1024 * 1024

// 可取消阻塞 HTTP（协程取消 → call.cancel 掐 socket）——工具在生成里跑，用户按停要能立刻醒
private suspend fun hanimeGet(url: String, cookie: String, http: OkHttpClient): Fetch = try {
    val request = Request.Builder()
        .url(url)
        .header("User-Agent", UA)
        .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
        .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8,zh-TW;q=0.7")
        .header("Referer", "$HANIME_BASE_URL/")
        .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
        .build()
    http.newCall(request).executeCancellable().use { response ->
        val rawBody = response.body
        if (rawBody.contentLength() > MAX_HANIME_BODY_BYTES.toLong()) {
            return@use Fetch.Fail("页面响应体超过 4 MiB 安全上限")
        }
        val bodyBytes = rawBody.byteStream().use { readHanimeBodyCapped(it, MAX_HANIME_BODY_BYTES) }
            ?: return@use Fetch.Fail("页面响应体超过 4 MiB 安全上限")
        val body = String(bodyBytes, Charsets.UTF_8)
        when {
            response.code == 403 || response.code == 503 ||
                body.contains("Just a moment") || body.contains("cf-chl") ->
                Fetch.Fail("被 Cloudflare 拦截（HTTP ${response.code}）。请在「设置 → 工具集合 → 本地工具 → Hanime1 → 右上角设置」粘贴浏览器 Cookie（含 cf_clearance）后重试")
            !response.isSuccessful -> Fetch.Fail("HTTP ${response.code}")
            else -> Fetch.Ok(body)
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    MineLog.w("HanimeTools", "Hanime 请求失败：$url", e)
    Fetch.Fail(e.message ?: e.javaClass.simpleName)
}

private fun readHanimeBodyCapped(stream: InputStream, limit: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    var total = 0
    while (true) {
        val want = minOf(buf.size, limit + 1 - total)
        val n = stream.read(buf, 0, want)
        if (n < 0) break
        total += n
        if (total > limit) return null
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

private fun jsonStr(json: JsonElement?, default: String = ""): String = json?.jsonPrimitive?.contentOrNull ?: default
private fun jsonInt(json: JsonElement?, default: Int = 0): Int = json?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: default

// 枚举参数：「全部」或非法值归一为空串（= 不限）。
private fun enumArg(arguments: JsonObject, key: String, options: List<String>): String {
    val v = jsonStr(arguments[key])
    return if (v.isBlank() || v == "全部" || v !in options) "" else v
}

// 1. hanime_search
private class HanimeSearchTool(
    private val settings: ToolSettingsRepository,
    private val http: OkHttpClient,
) : Tool {
    override val definition = ToolDefinition(
        name = "hanime_search",
        description = "Hanime平台里番动漫搜索，返回列表",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("query", buildJsonObject { put("type", "string"); put("description", "搜索关键词，留空 = 按筛选条件浏览") })
                    put("genre", buildJsonObject { put("type", "string"); put("description", "影片类型，默认不限"); put("enum", buildJsonArray { GENRE_OPTIONS.forEach { add(it) } }) })
                    put("sort", buildJsonObject { put("type", "string"); put("description", "排序方式，默认站点排序"); put("enum", buildJsonArray { SORT_OPTIONS.forEach { add(it) } }) })
                    put("duration", buildJsonObject { put("type", "string"); put("description", "影片时长，默认不限"); put("enum", buildJsonArray { DURATION_OPTIONS.forEach { add(it) } }) })
                    put("page", buildJsonObject { put("type", "integer"); put("description", "页码，默认1"); put("default", 1) })
                },
            )
        },
        source = ToolSource.LOCAL,
        group = HANIME_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val query = jsonStr(arguments["query"])
        val genre = enumArg(arguments, "genre", GENRE_OPTIONS)
        val sort = enumArg(arguments, "sort", SORT_OPTIONS)
        val duration = enumArg(arguments, "duration", DURATION_OPTIONS)
        val page = jsonInt(arguments["page"], 1).coerceAtLeast(1)

        val qs = listOf("query" to query, "genre" to genre, "sort" to sort, "duration" to duration, "page" to page.toString())
            .joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }

        when (val fetch = hanimeGet("$SEARCH_URL?$qs", settings.hanimeCookie.first(), http)) {
            is Fetch.Fail -> ToolResultContent("❌ 抓取失败: ${fetch.message}", isError = true)
            is Fetch.Ok -> {
                val videos = parseSearchPage(fetch.html)
                if (videos.isEmpty()) return@withContext ToolResultContent("未找到符合条件的视频。")
                ToolResultContent(formatSearchResult(videos, page))
            }
        }
    }
}

private fun formatSearchResult(videos: List<HanimeVideo>, page: Int): String {
    val sb = StringBuilder()
    sb.appendLine("🔍 Hanime1 搜索结果（第 $page 页，共 ${videos.size} 部）")
    sb.appendLine("=".repeat(20))
    videos.forEachIndexed { i, v ->
        sb.appendLine()
        sb.appendLine("${i + 1}. ${v.title}")
        sb.appendLine("   视频ID: ${v.vid}")
        sb.appendLine("   链接: ${v.url}")
        sb.appendLine("   时长: ${v.duration} | 好评率: ${v.rating} | 播放量: ${v.views}")
        sb.appendLine("   作者: ${v.author} | 发布: ${v.publishDate}")
        if (v.thumbnail.isNotBlank()) sb.appendLine("   缩略图: ${v.thumbnail}")
    }
    sb.appendLine()
    sb.appendLine("（获取详情：调用 hanime_details，传入上面的链接或视频ID）")
    return sb.toString()
}

// 2. hanime_details
private class HanimeDetailsTool(
    private val settings: ToolSettingsRepository,
    private val http: OkHttpClient,
) : Tool {
    override val definition = ToolDefinition(
        name = "hanime_details",
        description = "按视频链接或 ID 获取 Hanime1 视频详情、播放链接及系列信息。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("video", buildJsonObject { put("type", "string"); put("description", "视频链接或纯数字 ID") })
                },
            )
            put("required", buildJsonArray { add("video") })
        },
        source = ToolSource.LOCAL,
        group = HANIME_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: com.mine.mio.core.domain.tool.ToolCallContext): ToolResultContent = withContext(Dispatchers.IO) {
        val vid = extractVid(jsonStr(arguments["video"]))
        if (vid.isBlank()) return@withContext ToolResultContent("❌ 无法识别视频 ID，请传入有效的视频链接或纯数字 ID。", isError = true)

        when (val fetch = hanimeGet("$HANIME_BASE_URL/watch?v=$vid", settings.hanimeCookie.first(), http)) {
            is Fetch.Fail -> ToolResultContent("❌ 详情解析失败: ${fetch.message}", isError = true)
            is Fetch.Ok -> ToolResultContent(formatDetails(parseWatchPage(fetch.html, vid)))
        }
    }
}

private fun formatDetails(d: HanimeDetails): String {
    val sb = StringBuilder()
    sb.appendLine("📺 ${d.title}")
    sb.appendLine("=".repeat(20))
    sb.appendLine("视频ID: ${d.vid}")
    sb.appendLine("页面链接: ${d.watchUrl}")
    sb.appendLine("作者/社团: ${d.author.ifBlank { "未知" }}")
    if (d.sources.isNotEmpty()) {
        sb.appendLine()
        sb.appendLine("【播放直链】")
        d.sources.forEach { sb.appendLine("  ${it.resolution}: ${it.url}") }
    }
    sb.appendLine()
    sb.appendLine("【简介】${d.description}")
    if (d.tags.isNotEmpty()) {
        sb.appendLine()
        sb.appendLine("【标签(${d.tags.size})】${d.tags.joinToString(" / ")}")
    }
    sb.appendLine()
    if (d.playlistTitle != null && d.playlistVideos.isNotEmpty()) {
        sb.appendLine("【系列清单】${d.playlistTitle}（共 ${d.playlistVideos.size} 部）")
        d.playlistVideos.forEachIndexed { i, v ->
            val mark = if (v.isCurrent) "  ← 当前" else ""
            sb.appendLine("  ${i + 1}. ${v.title}（时长: ${v.duration}）[ID: ${v.vid}]$mark")
        }
    } else {
        sb.appendLine("【系列清单】无")
    }
    return sb.toString()
}

// Hanime1 本地工具清单（2 个子工具）；settings 由 app DI 注入（Cookie 现读现用）。
// http 从共享 OkHttp 客户端派生一次（base.newBuilder()，共享连接池），两个子工具共用。
fun hanimeTools(settings: ToolSettingsRepository, base: OkHttpClient): List<Tool> {
    val http = base.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    return listOf(HanimeSearchTool(settings, http), HanimeDetailsTool(settings, http))
}

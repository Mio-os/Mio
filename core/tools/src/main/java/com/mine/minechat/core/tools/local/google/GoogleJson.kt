package com.mine.minechat.core.tools.local.google

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

// 抽取回执 JSON → 结果模型的解析与格式化输出（纯 Kotlin，JVM 可测）。
// 约定：抽取脚本产出 {"results":[…]} / {"ai_overview":…,"visual_matches":[…],"product_results":[…]}，
// 兜底字段 raw = 页面原文片段（结构化零命中时给模型自判）。
internal object GoogleJson {

    private val JSON = Json { ignoreUnknownKeys = true }

    // 风控拦截识别：finalUrl 落到 /sorry/ 或页面文本带风控标记。
    // 返回 null = 未被拦；非 null = 可读错误文本（不缓存、不重试）。
    fun blockedMessage(finalUrl: String, pageText: String): String? {
        if (finalUrl.contains("/sorry/")) {
            return "谷歌风控拦截（/sorry/ 验证页）：本次搜索被限流。" +
                "稍后重试、换网络，或让用户在浏览器里过一次验证。"
        }
        val head = pageText.substring(0, minOf(400, pageText.length)).lowercase()
        val hit = "unusual traffic" in head || "recaptcha" in head || "not a robot" in head
        if (!hit) return null
        return "谷歌风控拦截（验证码页）：本次搜索被限流。稍后重试或换网络。"
    }

    // SERP / 新闻共用格式化：null = 无结构化结果（调用方走兜底，不缓存）。
    fun formatSerpOrNull(query: String, kind: String, json: String): String? {
        val results = arrayField(json, "results") ?: return null
        if (results.isEmpty()) return null
        val sb = StringBuilder(256)
        sb.append("谷歌").append(kind).append("结果：").append(query).append('\n')
        results.forEachIndexed { i, el ->
            val o = el.jsonObject
            sb.append(i + 1).append(". ").append(str(o, "title")).append('\n')
            sb.append("   URL: ").append(str(o, "url")).append('\n')
            val source = str(o, "source")
            val time = str(o, "time")
            if (source.isNotBlank() || time.isNotBlank()) {
                sb.append("   来源: ").append(listOf(source, time).filter { it.isNotBlank() }.joinToString(" - ")).append('\n')
            }
            val snippet = str(o, "snippet")
            if (snippet.isNotBlank()) sb.append("   ").append(snippet).append('\n')
        }
        return sb.toString().trimEnd()
    }

    // 图搜格式化：null = 无结构化结果。
    fun formatImagesOrNull(query: String, json: String): String? {
        val results = arrayField(json, "results") ?: return null
        if (results.isEmpty()) return null
        val sb = StringBuilder(256)
        sb.append("谷歌图片结果：").append(query).append('\n')
        results.forEachIndexed { i, el ->
            val o = el.jsonObject
            sb.append(i + 1).append(". ").append(str(o, "title").ifBlank { "（无标题）" }).append('\n')
            sb.append("   缩略图: ").append(str(o, "thumbnail")).append('\n')
            sb.append("   原图: ").append(str(o, "url")).append('\n')
        }
        return sb.toString().trimEnd()
    }

    // Lens 格式化：null = 无结构化结果。
    fun formatLensOrNull(json: String): String? {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val ai = str(root, "ai_overview")
        val matches = (root["visual_matches"] as? JsonArray)
            ?.filterIsInstance<JsonObject>().orEmpty()
        val products = (root["product_results"] as? JsonArray)
            ?.filterIsInstance<JsonObject>().orEmpty()
        if (ai.isBlank() && matches.isEmpty() && products.isEmpty()) return null
        val sb = StringBuilder(256)
        if (ai.isNotBlank()) {
            sb.append("图像识别（AI 概览）：").append(ai.trim()).append('\n')
        }
        if (matches.isNotEmpty()) {
            sb.append('\n').append("视觉匹配：").append('\n')
            matches.take(6).forEachIndexed { i, m ->
                sb.append(i + 1).append(". ").append(str(m, "name")).append('\n')
                if (str(m, "source").isNotBlank()) sb.append("   来源: ").append(str(m, "source")).append('\n')
                if (str(m, "url").isNotBlank()) sb.append("   URL: ").append(str(m, "url")).append('\n')
            }
        }
        if (products.isNotEmpty()) {
            sb.append('\n').append("商品结果：").append('\n')
            products.take(5).forEachIndexed { i, p ->
                sb.append(i + 1).append(". ").append(str(p, "name")).append('\n')
                val price = str(p, "price")
                if (price.isNotBlank()) sb.append("   价格: ").append(price).append('\n')
                if (str(p, "url").isNotBlank()) sb.append("   URL: ").append(str(p, "url")).append('\n')
            }
        }
        return sb.toString().trimEnd()
    }

    // 抽取脚本兜底字段：页面原文片段（结构化零命中时转给模型自判风控/DOM 变更）。
    fun rawOf(json: String): String {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return ""
        return str(root, "raw")
    }

    // 结构化零命中的兜底文案（D6：如实说没抽到 + 原文片段，不算错误）。
    fun fallbackText(raw: String): String {
        val snippet = raw.trim().replace(Regex("\n{3,}"), "\n\n")
        val head = if (snippet.length > 500) snippet.substring(0, 500) + "…" else snippet
        return buildString {
            append("页面已打开但未抽到结构化结果（可能是页面结构变更或区域版式差异）。")
            if (head.isBlank()) {
                append("页面正文为空，疑似被风控拦截或需要 JS 渲染更久。")
            } else {
                append('\n').append("页面片段（供你自行判断）：").append('\n').append(head)
            }
        }
    }

    // ---- 内部 ----

    private fun arrayField(json: String, name: String): List<JsonObject>? {
        val root = runCatching { JSON.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        val arr = (root[name] as? JsonArray) ?: return null
        return arr.filterIsInstance<JsonObject>()
    }

    private fun str(o: JsonObject, key: String): String =
        runCatching { o[key]?.jsonPrimitive?.content ?: "" }.getOrDefault("")
}

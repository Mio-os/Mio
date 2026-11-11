package com.mine.minechat.core.tools.local.google

import com.mine.minechat.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 谷歌图片搜索：关键词 → 缩略图/原图链接列表。
// 只回链接不回图片本体（R9：避免 MB 级二进制进上下文）；模型要看图自己走 read_image/多模态。
internal class GoogleImagesTool(
    private val grabber: GoogleGrabber,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_images",
        description = "谷歌图片搜索：按关键词返回图片的缩略图与原图链接列表（只回链接，不回图片本体）。" +
            "需要图片素材、配图参考或确认某事物长什么样时用本工具。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "图片搜索关键词")
                    })
                    put("num_results", buildJsonObject {
                        put("type", "integer")
                        put("description", "返回条数 1-10，默认 5")
                    })
                },
            )
            put("required", buildJsonArray { add("query") })
        },
        source = ToolSource.LOCAL,
        group = GOOGLE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val query = jsonStr(arguments["query"])
        if (query.isBlank()) return fail("未提供 query")
        val num = GoogleUrl.clampResults(jsonInt(arguments["num_results"], 5))
        val url = GoogleUrl.imagesUrl(query)
        return grabber.grabStructured("images|q=$query|n=$num", url, GoogleScript.images(num)) {
            GoogleJson.formatImagesOrNull(query, it)
        }
    }

    private fun fail(message: String): ToolResultContent = ToolResultContent("❌ $message", isError = true)
}

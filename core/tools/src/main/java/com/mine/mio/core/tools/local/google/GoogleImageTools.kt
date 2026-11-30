package com.mine.mio.core.tools.local.google

import com.mine.mio.core.domain.tool.GOOGLE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class GoogleImagesTool(
    private val grabber: GoogleGrabber,
) : Tool {

    override val definition = ToolDefinition(
        name = "google_images",
        description = "搜索 Google 图片，返回缩略图与原图链接，不返回图片本体。",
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
        access = ToolAccess.READ,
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

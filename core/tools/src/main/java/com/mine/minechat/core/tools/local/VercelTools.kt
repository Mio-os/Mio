package com.mine.minechat.core.tools.local

import com.mine.minechat.core.domain.repository.ToolSettingsRepository
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.domain.tool.VERCEL_GATEWAY_TOOL_ID
import com.mine.minechat.core.domain.tool.VercelGateway
import com.mine.minechat.core.domain.tool.VercelGatewayResult
import com.mine.minechat.core.domain.tool.VercelGatewayResult.Failure
import com.mine.minechat.core.model.ToolAccess
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val MAX_QUERY_CHARS = 128
private const val MAX_URL_CHARS = 8192

fun vercelTools(settings: ToolSettingsRepository, gateway: VercelGateway): List<Tool> = listOf(
    VercelTool(
        settings = settings,
        name = "vercel_deepseek_searh",
        description = "通过 Vercel AI Gateway 使用 DeepSeek 搜索公开网页，返回整理后的结果及可用来源。",
        input = "query",
        maxChars = MAX_QUERY_CHARS,
        invalidInput = "请输入 1–128 个字符的搜索词。",
        normalize = { it.takeIf { query -> query.codePointCount(0, query.length) in 1..MAX_QUERY_CHARS } },
        execute = gateway::search,
    ),
    VercelTool(
        settings = settings,
        name = "vercel_deepseek_fetch",
        description = "通过 Vercel AI Gateway 使用 DeepSeek 读取已知网址，返回网页内容摘要。",
        input = "url",
        maxChars = MAX_URL_CHARS,
        invalidInput = "请输入带主机名且无账号密码的 HTTP(S) 网址。",
        normalize = ::normalizeFetchUrl,
        execute = gateway::fetch,
    ),
)

private class VercelTool(
    private val settings: ToolSettingsRepository,
    name: String,
    description: String,
    private val input: String,
    maxChars: Int,
    private val invalidInput: String,
    private val normalize: (String) -> String?,
    private val execute: suspend (String) -> VercelGatewayResult,
) : Tool {
    override val definition = ToolDefinition(
        name = name,
        description = description,
        inputSchema = buildJsonObject {
            put("type", "object")
            put("required", JsonArray(listOf(JsonPrimitive(input))))
            put("properties", buildJsonObject {
                put(input, buildJsonObject {
                    put("type", "string")
                    put("minLength", 1)
                    put("maxLength", maxChars)
                })
            })
        },
        source = ToolSource.LOCAL,
        group = VERCEL_GATEWAY_TOOL_ID,
        access = ToolAccess.READ,
    )

    override suspend fun isAvailable(): Boolean = settings.vercelGatewayApiKey.first().isNotBlank()

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val value = (arguments[input] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.let(normalize)
            ?: return ToolResultContent(invalidInput, isError = true)
        return when (val result = execute(value)) {
            is VercelGatewayResult.Success -> ToolResultContent(buildString {
                appendLine(definition.name)
                appendLine("$input = $value")
                appendLine()
                append(result.text)
                if (result.sourceUrls.isNotEmpty()) {
                    append("\n\n来源\n")
                    append(result.sourceUrls.joinToString("\n"))
                }
            })
            is Failure -> ToolResultContent(result.toolMessage(), isError = true)
        }
    }
}

private fun normalizeFetchUrl(value: String): String? {
    if (value.length > MAX_URL_CHARS) return null
    if (!value.startsWith("https://", ignoreCase = true) && !value.startsWith("http://", ignoreCase = true)) return null
    return value.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
        ?.toString()?.takeIf { it.length <= MAX_URL_CHARS }
}

private fun Failure.toolMessage(): String = when (this) {
    Failure.NOT_CONFIGURED -> "请先在 Vercel AI Gateway 工具设置中保存 API Key。"
    Failure.AUTHENTICATION -> "Vercel AI Gateway API Key 无效。"
    Failure.ACCESS -> "当前 Vercel 账户没有访问此模型或工具的权限。"
    Failure.BUDGET -> "Vercel AI Gateway 余额不足或预算已用尽。"
    Failure.RATE_LIMIT -> "Vercel AI Gateway 请求限流，请稍后重试。"
    Failure.NETWORK -> "Vercel AI Gateway 连接失败或超时。"
    Failure.UPSTREAM -> "Vercel AI Gateway 或 DeepSeek 暂时无法完成请求。"
    Failure.INVALID_RESPONSE -> "Vercel AI Gateway 返回的内容不可用。"
    Failure.UNCONFIRMED_EXECUTION -> "Vercel AI Gateway 回执缺少 DeepSeek 工具执行证据。"
}

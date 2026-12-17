package com.mine.mio.core.tools.local

import com.mine.mio.core.domain.tool.SESSION_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolExecutionMode
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.tools.ToolOutputSpillStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

// 分段回查当前会话已落盘的工具超长输出（配合 ToolDispatcherImpl 溢出落盘自动揭示，严守会话隔离）。
class ReadToolOutputTool(
    private val spillStore: ToolOutputSpillStore,
) : Tool {

    override val definition = ToolDefinition(
        name = TOOL_NAME,
        description = "按 spill_id 分段回查当前会话中因超长而被落盘外置的工具输出原文。支持 offset+limit 切片或 tail_chars 尾读。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "spill_id",
                        buildJsonObject {
                            put("type", "string")
                            put("description", "截断提示里返回的 spill_id")
                        },
                    )
                    put(
                        "offset",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "起始字符偏移（默认 0）")
                        },
                    )
                    put(
                        "limit",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "返回字符上限（1..20000，默认 8000）")
                        },
                    )
                    put(
                        "tail_chars",
                        buildJsonObject {
                            put("type", "integer")
                            put("description", "可选：直接读取末尾 N 字符（1..20000；设置后忽略 offset/limit）")
                        },
                    )
                },
            )
            put("required", buildJsonArray { add("spill_id") })
        },
        source = ToolSource.LOCAL,
        group = SESSION_TOOL_ID,
        access = ToolAccess.READ,
        executionMode = ToolExecutionMode.EXCLUSIVE,
        approval = ToolApprovalPolicy.ALLOW,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        com.mine.mio.core.tools.ToolArgGuards.rejectUnknownKeys(arguments, ALLOWED_KEYS, TOOL_NAME)?.let { return it }
        val spillId = (arguments["spill_id"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (spillId.isEmpty()) return ToolResultContent("❌ 缺少参数 spill_id。", isError = true)
        val offset = com.mine.mio.core.tools.ToolArgGuards.optNonNegativeInt(arguments, "offset", 0)
        val limit = com.mine.mio.core.tools.ToolArgGuards.optPositiveInt(
            arguments,
            "limit",
            ToolOutputSpillStore.DEFAULT_READ_LIMIT,
            ToolOutputSpillStore.MAX_READ_LIMIT,
        )
        val tailChars = com.mine.mio.core.tools.ToolArgGuards.optPositiveIntOrNull(
            arguments,
            "tail_chars",
            ToolOutputSpillStore.MAX_READ_LIMIT,
        )

        val slice = spillStore.read(
            sessionId = call.sessionId,
            spillId = spillId,
            offsetChars = offset,
            limitChars = limit,
            tailChars = tailChars,
        ) ?: return ToolResultContent(
            "❌ 未找到当前会话下的工具输出记录 '$spillId'（可能已被清理或不属于当前会话）。",
            isError = true,
        )

        val endOffset = slice.offsetChars + slice.returnedChars
        val header = buildString {
            append("[spill_id=${slice.spillId} | chars ${slice.offsetChars}..$endOffset / ${slice.totalChars} | lines=${slice.totalLines}")
            if (slice.hasMore) append(" | next_offset=$endOffset")
            append("]\n")
        }
        return ToolResultContent(header + slice.content)
    }

    companion object {
        const val TOOL_NAME = "read_tool_output"
        private val ALLOWED_KEYS = setOf("spill_id", "offset", "limit", "tail_chars")
    }
}

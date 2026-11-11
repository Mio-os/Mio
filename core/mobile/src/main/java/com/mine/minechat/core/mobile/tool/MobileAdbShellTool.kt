package com.mine.minechat.core.mobile.tool

import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileAdb
import com.mine.minechat.core.model.ToolApprovalPolicy
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// ADB（Shizuku）裸 shell（M3）：危险模式——每次调用须用户在审批卡确认（approval = ASK）。
// 用于无障碍与常规工具做不到的系统级操作：am start / pm grant / dumpsys / settings put 等。
class MobileAdbShellTool(private val adb: MobileAdb) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_adb_shell",
        description = "以 ADB（shell）权限执行一条命令（需 Shizuku 已授权；每次调用需用户在审批卡确认）。" +
            "用于无障碍与常规工具做不到的系统级操作：am start（打开非导出页面）/ pm grant / dumpsys / settings 等。" +
            "非零退出码不是错误——原样回填 exit=N 供你自纠。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("command", schemaProp("string", "要执行的 shell 命令（单条，非交互）"))
                put("timeout_ms", schemaProp("integer", "超时毫秒，缺省 15000（1000~60000）"))
            })
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
        approval = ToolApprovalPolicy.ASK,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        if (!adb.ready) {
            return mobileErr(
                "ADB（Shizuku）未就绪：请到 本地工具 → Mobile use 工具 → 右上角设置 → ADB（Shizuku）分区授权",
            )
        }
        val command = arguments.optString("command") ?: return mobileErr("缺少参数 command（要执行的命令）")
        val timeout = (arguments.optInt("timeout_ms") ?: DEFAULT_TIMEOUT_MS)
            .coerceIn(1_000, 60_000).toLong()
        val result = adb.run(command, timeout)
        return ToolResultContent(
            "exit=${result.exitCode}\n${result.output.ifBlank { "（无输出）" }}",
        )
    }

    // 审批卡上显示命令原文（危险工具覆写，见 Tool.approvalDisplay 契约）
    override fun approvalDisplay(arguments: JsonObject): String =
        arguments.optString("command") ?: definition.name

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 15_000
    }
}

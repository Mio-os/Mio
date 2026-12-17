package com.mine.mio.core.device.tool

import com.mine.mio.core.device.DeviceBackend
import com.mine.mio.core.domain.tool.DEVICE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolApprovalPolicy
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import com.mine.mio.core.model.validateHttpUrl
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DeviceListAppsTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_list_apps",
        description = "列出当前设备上可启动应用或可见桌面窗口（名称 + 标识），可按子串过滤。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("filter", schemaProp("string", "按名称或标识子串过滤（不区分大小写）"))
                put("limit", schemaProp("integer", "最多返回条数，缺省 50"))
            })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val filter = arguments.optString("filter")
        val limit = arguments.optInt("limit")?.coerceIn(1, 200) ?: 50
        return backend.listApps(filter, limit).toToolResult { entries ->
            if (entries.isEmpty()) {
                ToolResultContent(if (filter == null) "当前没有可列出的应用/窗口" else "没有匹配「$filter」的应用/窗口")
            } else {
                val lines = entries.joinToString("\n") { "· ${it.label}（${it.id}）" }
                ToolResultContent("应用/窗口清单（最多 $limit 条）：\n$lines")
            }
        }
    }
}

class DeviceGetAppInfoTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_get_app_info",
        description = "查询指定应用的详细信息（Android 传包名，Windows 传进程名或窗口标题关键词）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("package", schemaProp("string", "目标应用标识（包名或进程名）"))
            })
            put("required", buildJsonArray { add("package") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val pkg = arguments.optString("package") ?: return deviceErr("缺少参数 package（应用标识）")
        return backend.getAppInfo(pkg).toToolResult(::ToolResultContent)
    }
}

class DeviceLaunchAppTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_launch_app",
        description = "打开或激活指定应用（Android 传包名，Windows 传进程名/可执行名如 notepad 或完整路径）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("package", schemaProp("string", "目标应用标识/可执行路径"))
            })
            put("required", buildJsonArray { add("package") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val pkg = arguments.optString("package") ?: return deviceErr("缺少参数 package（应用标识）")
        return backend.launchApp(pkg).toToolResult(::ToolResultContent)
    }
}

class DeviceOpenUrlTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_open_url",
        description = "用系统默认应用打开 http:// 或 https:// 网页链接。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("url", schemaProp("string", "目标 http:// 或 https:// 链接"))
            })
            put("required", buildJsonArray { add("url") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val unknown = arguments.keys.filter { it !in ALLOWED_ARGS }.sorted()
        if (unknown.isNotEmpty()) {
            return deviceErr("工具 'device_open_url' 收到未知参数 [${unknown.joinToString(", ")}]。合法参数列表：[url]。请移除未知字段后重试。")
        }
        val rawElem = arguments["url"]
        if (rawElem == null || rawElem is JsonNull) {
            return deviceErr("缺少参数 url（链接）")
        }
        val prim = rawElem as? JsonPrimitive
        if (prim == null || !prim.isString) {
            return deviceErr("参数 url 必须是字符串（合法参数列表：[url]）")
        }
        val rawUrl = prim.content
        if (rawUrl.isBlank()) {
            return deviceErr("缺少参数 url（链接）")
        }
        validateHttpUrl(rawUrl, "url")?.let { return deviceErr(it) }
        return backend.openUrl(rawUrl.trim()).toToolResult(::ToolResultContent)
    }

    private companion object {
        val ALLOWED_ARGS = setOf("url")
    }
}

class DeviceClipboardGetTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_clipboard_get",
        description = "读取系统剪贴板文本。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.READ,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        backend.clipboardGet().toToolResult { text ->
            if (text.isNullOrEmpty()) {
                ToolResultContent("剪贴板为空，或当前不可读。")
            } else {
                ToolResultContent("剪贴板内容（${text.length} 字符）：\n$text")
            }
        }
}

class DeviceClipboardSetTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_clipboard_set",
        description = "把文本写入系统剪贴板。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "要写入剪贴板的文本"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        access = com.mine.mio.core.model.ToolAccess.CHANGE,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val text = arguments.optString("text") ?: return deviceErr("缺少参数 text（要写入的内容）")
        return backend.clipboardSet(text).toToolResult(::ToolResultContent)
    }
}

class DeviceAdbShellTool(private val backend: DeviceBackend) : Tool {

    override val definition = ToolDefinition(
        name = "device_adb_shell",
        description = "在 Android 设备上以 ADB（Shizuku shell）权限执行一条系统级命令（调用审批按会话权限档位执行）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("command", schemaProp("string", "要执行的 shell 命令（单条，非交互）"))
                put("timeout_ms", schemaProp("integer", "超时毫秒，缺省 15000（1000~60000）"))
            })
            put("required", buildJsonArray { add("command") })
        },
        source = ToolSource.LOCAL,
        group = DEVICE_TOOL_ID,
        approval = ToolApprovalPolicy.ASK,
        access = com.mine.mio.core.model.ToolAccess.SHELL,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val command = arguments.optString("command") ?: return deviceErr("缺少参数 command（要执行的命令）")
        val timeout = (arguments.optInt("timeout_ms") ?: 15_000).coerceIn(1_000, 60_000).toLong()
        return backend.runAdbShell(command, timeout).toToolResult { res ->
            ToolResultContent("exit=${res.exitCode}\n${res.output.ifBlank { "（无输出）" }}")
        }
    }

    override fun approvalDisplay(arguments: JsonObject): String =
        arguments.optString("command") ?: definition.name
}

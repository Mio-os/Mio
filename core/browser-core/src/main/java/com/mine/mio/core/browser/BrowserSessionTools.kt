package com.mine.mio.core.browser

import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.model.ToolAccess
import com.mine.mio.core.model.ToolResultContent
import kotlinx.serialization.json.JsonObject

fun browserSessionTools(backend: BrowserBackend): List<Tool> = listOf(
    BrowserSessionTool(backend),
    BrowserTabsTool(backend),
    BrowserOpenTool(backend),
    BrowserHandoffTool(backend),
)

private class BrowserSessionTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_session",
        description = "管理全局浏览器实例生命周期：start 启动/唤出实例，status 查询当前运行态与全部标签页，close 关闭销毁全部页面释放内存（保留登录 Cookie）。未启动时直接调 browser_open 也会自动懒启动。",
        access = ToolAccess.WRITE,
        required = listOf("action"),
    ) {
        field("action", "实例动作", "start", "status", "close")
        field("url", "可选，仅 start：启动后直达的 HTTP(S) 网址")
        boolField("desktop", "可选，仅 start：是否以桌面版 UA 启动")
        boolField("reveal", "可选，仅 start：是否立即展开浏览器浮窗给用户看")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val payload = when (arguments.string("action")) {
            "status" -> backend.sessionStatus()
            "start" -> backend.sessionStart(
                sessionId = sid,
                rawUrl = arguments.string("url"),
                desktop = arguments.boolean("desktop"),
                reveal = arguments.boolean("reveal") == true,
            )
            "close" -> backend.sessionClose()
            else -> browserErrorPayload("invalid_action")
        }
        return jsonToolResult(payload)
    }
}

private class BrowserTabsTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_tabs",
        description = "管理浏览器实例内的多个标签页：list 列出全部标签页与活跃态，new 新建标签页（可带 url），switch 切换活跃页，close 关闭指定标签（或 all 清空）。",
        access = ToolAccess.WRITE,
        required = listOf("action"),
    ) {
        field("action", "标签页动作", "list", "new", "switch", "close")
        field("tab_id", "switch 或 close 必填的目标 tab_id；close 传 all 可关闭全部标签")
        field("url", "可选，仅 new：新标签页直达网址")
        boolField("desktop", "可选，仅 new：新标签页是否启用桌面版 UA")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateAllowedBrowserArgs("browser_tabs", arguments, ALLOWED_ARGS)?.let { return it }
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        return when (arguments.string("action")?.trim()) {
            "list" -> jsonToolResult(backend.tabsList())
            "new" -> backend.tabNew(sid, arguments.string("url"), arguments.boolean("desktop")).toToolResult(null)
            "switch" -> {
                val tabId = arguments.string("tab_id").orEmpty()
                if (tabId.isBlank()) jsonToolResult(browserErrorPayload("tab_id_required"))
                else jsonToolResult(backend.tabSwitch(tabId))
            }
            "close" -> {
                val tabId = arguments.string("tab_id").orEmpty()
                if (tabId.isBlank()) jsonToolResult(browserErrorPayload("tab_id_required"))
                else jsonToolResult(backend.tabClose(tabId))
            }
            else -> jsonToolResult(browserErrorPayload("invalid_action"))
        }
    }

    private companion object {
        val ALLOWED_ARGS = setOf("browser_id", "action", "tab_id", "url", "desktop")
    }
}

private class BrowserOpenTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_open",
        description = "在全局浏览器中打开 HTTP(S) 网页（未启动时自动懒启动），保留登录态与 Cookie 并返回首批控件；可选新开标签或切换桌面版。",
        access = ToolAccess.WRITE,
        required = listOf("url"),
    ) {
        field("url", "网页地址")
        boolField("new_tab", "可选，设为 true 在新标签页打开，不覆盖当前页")
        boolField("desktop", "可选，切换桌面版/移动版 User-Agent")
        boolField("trace_history", "可选，记录导航前后的浏览器历史及索引")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateAllowedBrowserArgs("browser_open", arguments, ALLOWED_ARGS)?.let { return it }
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val rawUrl = arguments.string("url").orEmpty()
        if (browserUrl(rawUrl) == null) return browserError("invalid_url")
        val trace = if (traceBrowserHistory(null, arguments.boolean("trace_history"))) {
            BrowserTraceCall(sid, call.callId, "browser_open", arguments)
        } else null
        return backend.open(
            sessionId = sid,
            rawUrl = rawUrl,
            newTab = arguments.boolean("new_tab") == true,
            desktop = arguments.boolean("desktop"),
            trace = trace,
        ).toToolResult(null)
    }

    private companion object {
        val ALLOWED_ARGS = setOf("browser_id", "url", "new_tab", "desktop", "trace_history")
    }
}

private class BrowserHandoffTool(private val backend: BrowserBackend) : Tool {
    override val definition = browserToolDef(
        name = "browser_handoff",
        description = "遇到登录、二步验证、人机验证码（CAPTCHA）、支付确认或权限授权时调用：切换为手动接管交给用户操作。绝不尝试绕过验证码。",
        access = ToolAccess.WRITE,
        required = listOf("reason"),
    ) {
        field("reason", "简明告知用户需要在浏览器中完成的操作")
        field("kind", "交接原因分类", "login", "captcha", "payment", "permission", "other")
    }

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        validateBrowserId(arguments)?.let { return it }
        val sid = call.sessionId.takeIf { it.isNotBlank() } ?: return browserError("needs_chat_session")
        val reason = arguments.string("reason")?.trim().orEmpty()
        if (reason.isEmpty()) return jsonToolResult(browserErrorPayload("reason_required"))
        val kind = arguments.string("kind")?.takeIf { it in setOf("login", "captcha", "payment", "permission", "other") } ?: "other"
        return jsonToolResult(backend.handoff(sid, reason, kind))
    }
}

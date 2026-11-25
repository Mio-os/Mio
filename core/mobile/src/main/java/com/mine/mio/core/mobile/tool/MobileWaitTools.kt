package com.mine.mio.core.mobile.tool

import android.view.accessibility.AccessibilityEvent
import com.mine.mio.core.domain.tool.MOBILE_TOOL_ID
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.mobile.MobileBridge
import com.mine.mio.core.mobile.MobileNodeFinder
import com.mine.mio.core.model.ToolDefinition
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.ToolSource
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 同步原语 wait_for：等元素出现 / 等应用前台 / 固定等待（事件驱动，非轮询）。
// 超时不是错误（返回当前状态供模型决定重试或换路）——工具组稳定性的命脉（方案 D6）。
class MobileWaitForTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_wait_for",
        description = "等待界面文本出现（element）、应用到前台（package）或固定时长（duration_ms）。" +
            "每次选一种；同时提供时只执行 duration_ms > package > element 中优先级最高的一项。" +
            "timeout_ms 缺省 10000，固定等待也受其限制。超时返回当前状态，不作为错误。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("element", schemaProp("string", "等待出现的文本（包含匹配）"))
                put("package", schemaProp("string", "等待到前台的应用包名"))
                put("duration_ms", schemaProp("integer", "固定等待毫秒数"))
                put("timeout_ms", schemaProp("integer", "总超时毫秒，缺省 10000"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val timeout = (arguments.optInt("timeout_ms") ?: DEFAULT_TIMEOUT).coerceAtLeast(MIN_TIMEOUT)
        val element = arguments.optString("element")
        val pkg = arguments.optString("package")
        val duration = arguments.optInt("duration_ms")
        if (element == null && pkg == null && duration == null) {
            return mobileErr("至少提供 element / package / duration_ms 之一")
        }
        if (duration != null) {
            val waited = duration.coerceAtMost(timeout)
            delay(waited.toLong())
            return ToolResultContent("已等待 $waited ms")
        }
        requireService(bridge)?.let { return it }
        if (pkg != null) {
            if (bridge.currentPackage == pkg) return ToolResultContent("已在前台：$pkg")
            val got = withTimeoutOrNull(timeout.toLong()) {
                bridge.events.first {
                    it.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                        it.packageName?.toString() == pkg
                }
            }
            return if (got != null) {
                ToolResultContent("已等到：$pkg 到前台")
            } else {
                ToolResultContent(
                    "超时 $timeout ms：$pkg 未到前台（当前前台 = ${bridge.currentPackage.ifBlank { "未知" }}）",
                )
            }
        }
        val target = element ?: return mobileErr("缺少等待条件")
        val found = withTimeoutOrNull(timeout.toLong()) {
            while (currentCoroutineContext().isActive) {
                val roots = bridge.allRoots()
                if (roots.isNotEmpty() &&
                    MobileNodeFinder.find(roots, target, null, null, false, 1).isNotEmpty()
                ) {
                    return@withTimeoutOrNull true
                }
                bridge.events.first()
            }
            false
        }
        return if (found == true) {
            ToolResultContent("已等到：文本「$target」出现")
        } else {
            ToolResultContent(
                "超时 $timeout ms：未等到「$target」（当前前台 = ${bridge.currentPackage.ifBlank { "未知" }}）",
            )
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT = 10_000
        private const val MIN_TIMEOUT = 100
    }
}

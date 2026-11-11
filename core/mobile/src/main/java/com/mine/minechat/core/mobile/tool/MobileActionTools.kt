package com.mine.minechat.core.mobile.tool

import android.accessibilityservice.AccessibilityService
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileAdb
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 手势四件：tap / long_press / swipe / system_action。
// M3：无障碍手势被拦截（安全弹窗/自绘菜单）时，若 ADB（Shizuku）已授权自动回退 input 命令。

class MobileTapTool(
    private val bridge: MobileBridge,
    private val adb: MobileAdb,
) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_tap",
        description = "点击屏幕上指定坐标（像素）。坐标来自 mobile_dump_ui / mobile_find_element 的 bounds 与 center。" +
            "能用 mobile_click_element（语义点击）就优先用它；本工具用于 Canvas/游戏/WebView 等无障碍树不可见区域。" +
            "无障碍手势被拦截时若 ADB 已授权会自动改走 input tap。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("x", schemaProp("integer", "横坐标（像素）"))
                put("y", schemaProp("integer", "纵坐标（像素）"))
            })
            put("required", buildJsonArray { add("x"); add("y") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val x = arguments.optInt("x") ?: return mobileErr("缺少参数 x（横坐标像素）")
        val y = arguments.optInt("y") ?: return mobileErr("缺少参数 y（纵坐标像素）")
        val size = bridge.screenSize()
        if (size != null && (x !in 0 until size.first || y !in 0 until size.second)) {
            return mobileErr("坐标 ($x, $y) 超出屏幕范围 ${size.first}x${size.second}")
        }
        if (bridge.tap(x, y)) {
            return ToolResultContent("已点击 ($x, $y)。界面若有变化，可用 mobile_wait_for 等结果就绪")
        }
        return adbFallback(adb, "input tap $x $y", "点击 ($x, $y)")
    }
}

// 长按（M2 P1）：弹出上下文菜单/进入选择模式
class MobileLongPressTool(
    private val bridge: MobileBridge,
    private val adb: MobileAdb,
) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_long_press",
        description = "长按屏幕上指定坐标（弹出菜单/进入多选模式）。坐标来自 mobile_dump_ui / " +
            "mobile_find_element 的 bounds 与 center；duration_ms 缺省 800。无障碍手势被拦截时若 ADB 已授权自动回退。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("x", schemaProp("integer", "横坐标（像素）"))
                put("y", schemaProp("integer", "纵坐标（像素）"))
                put("duration_ms", schemaProp("integer", "长按时长毫秒，缺省 800（200~3000）"))
            })
            put("required", buildJsonArray { add("x"); add("y") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val x = arguments.optInt("x") ?: return mobileErr("缺少参数 x（横坐标像素）")
        val y = arguments.optInt("y") ?: return mobileErr("缺少参数 y（纵坐标像素）")
        val duration = arguments.optInt("duration_ms")?.toLong() ?: DEFAULT_DURATION_MS
        val size = bridge.screenSize()
        if (size != null && (x !in 0 until size.first || y !in 0 until size.second)) {
            return mobileErr("坐标 ($x, $y) 超出屏幕范围 ${size.first}x${size.second}")
        }
        if (bridge.longPress(x, y, duration)) {
            return ToolResultContent("已长按 ($x, $y) ${duration}ms")
        }
        return adbFallback(adb, "input swipe $x $y ${x + 1} $y $duration", "长按 ($x, $y)")
    }

    companion object {
        private const val DEFAULT_DURATION_MS = 800L
    }
}

class MobileSwipeTool(
    private val bridge: MobileBridge,
    private val adb: MobileAdb,
) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_swipe",
        description = "在屏幕上滑动（滚动列表/翻页/切换页面）。direction 是手指移动方向：" +
            "up = 手指上划（内容上滚，往下看更多），down/left/right 同理。distance 为滑动距离占屏幕的比例 0.1~1.0，缺省 0.5。" +
            "无障碍手势被拦截时若 ADB 已授权自动回退 input swipe。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("direction", schemaProp("string", "手指移动方向：up / down / left / right"))
                put("distance", schemaProp("number", "滑动距离占屏幕比例 0.1~1.0，缺省 0.5"))
            })
            put("required", buildJsonArray { add("direction") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val direction = arguments.optString("direction")?.lowercase()
            ?: return mobileErr("缺少参数 direction（up/down/left/right）")
        val distance = arguments.optDouble("distance")?.toFloat() ?: 0.5f
        val coords = bridge.swipeCoords(direction, distance)
            ?: return mobileErr("滑动未完成（方向不合法或屏幕信息未就绪）")
        val (start, end) = coords
        if (bridge.swipe(direction, distance)) {
            return ToolResultContent("已向 $direction 滑动（距离比例 $distance）。列表内容变化后可重新 mobile_dump_ui")
        }
        return adbFallback(
            adb,
            "input swipe ${start[0]} ${start[1]} ${end[0]} ${end[1]} $SWIPE_MS",
            "向 $direction 滑动",
        )
    }

    companion object {
        private const val SWIPE_MS = 300L
    }
}

class MobileSystemActionTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_system_action",
        description = "系统级导航：back=返回 / home=回桌面 / recents=最近任务 / notifications=展开通知栏。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("action", schemaProp("string", "back / home / recents / notifications"))
            })
            put("required", buildJsonArray { add("action") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val action = arguments.optString("action")?.lowercase()
            ?: return mobileErr("缺少参数 action（back/home/recents/notifications）")
        val global = when (action) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            else -> return mobileErr("action 只支持 back / home / recents / notifications")
        }
        return if (bridge.globalAction(global)) {
            ToolResultContent("已执行系统导航：$action")
        } else {
            mobileErr("系统导航执行失败（个别 ROM 可能限制 recents）")
        }
    }
}

// ADB 手势兜底共用件：已授权 = 执行并回结果；未授权 = 可读引导（提示开 ADB 通道）
internal suspend fun adbFallback(adb: MobileAdb, command: String, what: String): ToolResultContent {
    if (!adb.ready) {
        return mobileErr(
            "$what 未完成（无障碍手势被系统取消）。可开启 ADB（Shizuku）通道兜底：" +
                "本地工具 → Mobile use 工具 → 右上角设置 → ADB（Shizuku）",
        )
    }
    val result = adb.run(command)
    return if (result.exitCode == 0) {
        ToolResultContent("已通过 ADB 完成：$what")
    } else {
        mobileErr("$what 失败：无障碍手势被取消，ADB 回退也失败（${result.output.take(200)}）")
    }
}

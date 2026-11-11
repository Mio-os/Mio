package com.mine.minechat.core.mobile.tool

import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.mobile.MobileNodeFinder
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 控件四件：click_element / input_text / launch_app / scroll_to_element。
// M3 起查找遍历全窗口根（弹窗/菜单/对话框是独立 window）。

class MobileClickElementTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_click_element",
        description = "按文本/id/描述找到控件并语义点击（performAction，点的是控件本身，抗布局变化；优先于坐标点击）。" +
            "遍历全部窗口——弹窗/菜单/对话框里的按钮也能点。控件自身不可点时会向上找最近的可点祖先。未命中时返回相近候选。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "按显示文本查找（包含匹配）"))
                put("id", schemaProp("string", "按控件资源 id 查找"))
                put("desc", schemaProp("string", "按内容描述查找"))
                put("exact", schemaProp("boolean", "true = 精确全等；缺省 false = 包含"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return mobileErr("当前无法读取界面（前台可能是锁屏或界面未就绪）")
        val text = arguments.optString("text")
        val id = arguments.optString("id")
        val desc = arguments.optString("desc")
        if (text == null && id == null && desc == null) {
            return mobileErr("至少提供 text / id / desc 之一作为查找条件")
        }
        val exact = arguments.optBoolean("exact") ?: false
        val found = MobileNodeFinder.find(roots, text, id, desc, exact, 1)
        if (found.isEmpty()) {
            val near = if (text != null) {
                MobileNodeFinder.nearestTextHits(roots, text, 5)
            } else {
                emptyList()
            }
            val candidates = if (near.isEmpty()) {
                "屏幕上没有带文本的控件可作候选"
            } else {
                "相近候选：\n${formatHits(near)}"
            }
            return ToolResultContent("未找到可点击的控件。$candidates\n可先用 mobile_dump_ui 查看当前界面结构。")
        }
        val node = found.first()
        return if (MobileNodeFinder.click(node)) {
            val label = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
                .ifBlank { node.viewIdResourceName.orEmpty() }
            ToolResultContent("已点击「${label}」。界面若有变化，可用 mobile_wait_for 等结果就绪")
        } else {
            mobileErr("控件不可点击（自身与祖先都无点击能力），可改用 mobile_tap 点它的中心坐标")
        }
    }
}

class MobileInputTextTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_input_text",
        description = "向屏幕上的输入框输入文本（直接设置输入框内容，支持中文与任意字符）。" +
            "可选 target_text/target_id/target_desc 先点击定位输入框；不提供目标 = 输入到当前聚焦的输入框。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "要输入的完整文本"))
                put("target_text", schemaProp("string", "先点击这个文本所在的控件来聚焦输入框（可选）"))
                put("target_id", schemaProp("string", "按控件 id 定位输入框（可选）"))
                put("target_desc", schemaProp("string", "按内容描述定位输入框（可选）"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val text = arguments.optString("text") ?: return mobileErr("缺少参数 text（要输入的内容）")
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return mobileErr("当前无法读取界面（前台可能是锁屏或界面未就绪）")
        val target = MobileNodeFinder.find(
            roots,
            arguments.optString("target_text"),
            arguments.optString("target_id"),
            arguments.optString("target_desc"),
            false,
            1,
        ).firstOrNull()
        if (target != null) {
            if (!MobileNodeFinder.click(target)) return mobileErr("目标控件不可点击，无法聚焦输入框")
            delay(FOCUS_SETTLE_MS)
        }
        val editable = MobileNodeFinder.focusedEditable(bridge.allRoots().ifEmpty { roots })
            ?: return mobileErr("屏幕上没有聚焦的可编辑输入框；先用 mobile_click_element 点击输入框再输入")
        return if (MobileNodeFinder.setText(editable, text)) {
            ToolResultContent("已输入 ${text.length} 个字符")
        } else {
            mobileErr("输入失败（该输入框可能限制程序化设置，可改用系统输入法手动输入）")
        }
    }

    companion object {
        private const val FOCUS_SETTLE_MS = 300L
    }
}

// 滚动直到目标出现（M2 P1）：列表找目标的标准原语，比反复 swipe + dump 高效
class MobileScrollToElementTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_scroll_to_element",
        description = "滚动屏幕直到目标控件出现（列表找目标的标准做法，比反复 mobile_swipe + mobile_dump_ui 高效）。" +
            "direction 缺省 up（手指上划 = 往下看更多）；找到后可用 mobile_click_element 点击。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "目标控件的显示文本（包含匹配）"))
                put("id", schemaProp("string", "按控件资源 id 匹配（可选）"))
                put("desc", schemaProp("string", "按内容描述匹配（可选）"))
                put("direction", schemaProp("string", "滚动方向 up/down/left/right，缺省 up"))
                put("max_swipes", schemaProp("integer", "最多滚动次数，缺省 6"))
            })
            put("required", buildJsonArray { add("text") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val text = arguments.optString("text") ?: return mobileErr("缺少参数 text（目标控件文本）")
        val id = arguments.optString("id")
        val desc = arguments.optString("desc")
        val direction = arguments.optString("direction")?.lowercase() ?: "up"
        val maxSwipes = arguments.optInt("max_swipes")?.coerceIn(1, 20) ?: 6
        var swipes = 0
        while (true) {
            val roots = bridge.allRoots()
            if (roots.isNotEmpty() && MobileNodeFinder.find(roots, text, id, desc, false, 1).isNotEmpty()) {
                return ToolResultContent(
                    if (swipes == 0) "目标已在当前屏幕：「$text」" else "已滚动 $swipes 次找到「$text」",
                )
            }
            if (swipes >= maxSwipes) break
            if (!bridge.swipe(direction, SCROLL_DISTANCE)) return mobileErr("滚动失败（方向不合法或手势被取消）")
            swipes++
            delay(SCROLL_SETTLE_MS)
        }
        return ToolResultContent(
            "滚动 $swipes 次未见「$text」：可能不在列表里，或试试反方向（direction=${if (direction == "up") "down" else "up"}）",
        )
    }

    companion object {
        private const val SCROLL_DISTANCE = 0.5f
        private const val SCROLL_SETTLE_MS = 450L
    }
}

class MobileLaunchAppTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_launch_app",
        description = "打开另一个应用（按包名，如 com.tencent.mm）。包名可由 mobile_get_current_app 观察、或让用户告知。" +
            "打开后建议用 mobile_wait_for(package=...) 等它到前台再继续操作。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("package", schemaProp("string", "目标应用包名"))
            })
            put("required", buildJsonArray { add("package") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        // launch 走普通 startActivity，不需要无障碍；但后续操作需要，文案里提前引导
        val pkg = arguments.optString("package") ?: return mobileErr("缺少参数 package（应用包名）")
        bridge.launchApp(pkg)?.let { return mobileErr(it) }
        return if (bridge.connected) {
            ToolResultContent("已请求打开 $pkg。用 mobile_wait_for 等它到前台，再用 mobile_get_current_app 核对")
        } else {
            ToolResultContent("已请求打开 $pkg（无障碍服务未启用，后续读取/操作界面需先启用）")
        }
    }
}

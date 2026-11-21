package com.mine.minechat.core.mobile.tool

import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileAdb
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.mobile.MobileNodeFinder
import com.mine.minechat.core.mobile.MobileTreeOptions
import com.mine.minechat.core.mobile.MobileUiTree
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// 感知五件 + Toast 精读口：dump_ui / find_element / get_current_app / read_notifications / read_toast。
// M3 起 dump/find 遍历全窗口根（弹窗/菜单/对话框是独立 window）；dump_ui 另有 via_adb 档（uiautomator dump）。

class MobileDumpUiTool(
    private val bridge: MobileBridge,
    private val adb: MobileAdb,
) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_dump_ui",
        description = "读取当前屏幕的界面控件树，返回精简 XML（默认只保留可交互或带文本的节点：" +
            "文本/描述/控件id/类名/屏幕坐标/交互标志）。已遍历全部窗口（弹窗/菜单/对话框都能看到）。" +
            "查找单个控件优先用 mobile_find_element（更省 token）。若弹窗内容仍缺失，可传 via_adb=true " +
            "用 uiautomator dump 采集（需 ADB（Shizuku）已授权）。Canvas/游戏画面不在任何树里，用 mobile_screenshot。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("full", schemaProp("boolean", "true = 不过滤（含全部节点，体积大）；缺省 false"))
                put("via_adb", schemaProp("boolean", "true = 用 uiautomator dump 采集（全窗口 XML，体积大；需 ADB 已授权）；缺省 false = 无障碍树"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val viaAdb = arguments.optBoolean("via_adb") ?: false
        if (viaAdb) return dumpViaAdb(adb)
        requireService(bridge)?.let { return it }
        val roots = bridge.allRoots()
        if (roots.isEmpty()) return mobileErr("当前无法读取界面（前台可能是锁屏，或目标界面尚未就绪）")
        val full = arguments.optBoolean("full") ?: false
        val snapshot = MobileNodeFinder.snapshotWindows(roots, MobileTreeOptions.DEFAULT_MAX_DEPTH)
        return ToolResultContent(MobileUiTree.serialize(snapshot, MobileTreeOptions(full = full)))
    }

    private suspend fun dumpViaAdb(adb: MobileAdb): ToolResultContent {
        if (!adb.ready) {
            return mobileErr("ADB（Shizuku）未就绪：请到 本地工具 → Mobile use 工具 → 右上角设置 → ADB（Shizuku）分区授权")
        }
        val dump = adb.run("uiautomator dump /sdcard/window_dump.xml", DUMP_TIMEOUT_MS)
        if (dump.exitCode != 0) {
            return mobileErr("uiautomator dump 失败（界面在播放动画或系统限制）：${dump.output.take(200)}")
        }
        val xml = adb.run("cat /sdcard/window_dump.xml").output
        if (xml.isBlank()) return mobileErr("dump 文件为空")
        return ToolResultContent(
            if (xml.length > ADB_XML_CAP) xml.take(ADB_XML_CAP) + "\n<!-- 超长已截断 -->" else xml,
        )
    }

    companion object {
        private const val DUMP_TIMEOUT_MS = 20_000L
        private const val ADB_XML_CAP = 30_000
    }
}

class MobileFindElementTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_find_element",
        description = "按文本/控件 id/内容描述查找屏幕控件（遍历全部窗口，弹窗/菜单里的控件也能找到），" +
            "返回命中清单（序号、文本、屏幕坐标 bounds 与中心点、可交互标志）。" +
            "找到后点击优先用 mobile_click_element；坐标兜底用 mobile_tap(x, y)。未命中时返回最相近的候选控件。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("text", schemaProp("string", "按显示文本查找（包含匹配，不区分大小写）"))
                put("id", schemaProp("string", "按控件资源 id 查找（如 com.xx:id/xxx，包含匹配）"))
                put("desc", schemaProp("string", "按内容描述（contentDescription）查找"))
                put("exact", schemaProp("boolean", "true = 精确全等匹配；缺省 false = 包含匹配"))
                put("limit", schemaProp("integer", "最多返回条数，缺省 5"))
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
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 5
        val hits = MobileNodeFinder.find(roots, text, id, desc, exact, limit)
            .mapIndexed { i, node -> MobileNodeFinder.toHit(node, i) }
        if (hits.isEmpty()) {
            val near = if (text != null) MobileNodeFinder.nearestTextHits(roots, text, limit) else emptyList()
            val candidates = if (near.isEmpty()) {
                "屏幕上没有带文本的控件可作候选"
            } else {
                "相近候选：\n${formatHits(near)}"
            }
            return ToolResultContent("未找到匹配控件。$candidates\n可先用 mobile_dump_ui 查看当前界面结构。")
        }
        return ToolResultContent("命中 ${hits.size} 个：\n${formatHits(hits)}")
    }
}

class MobileGetCurrentAppTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_get_current_app",
        description = "获取当前前台应用：包名、Activity 类名、窗口标题。用于确认操作落在哪个应用、或核对跳转是否成功。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val root = bridge.rootNode()
        val pkg = bridge.currentPackage.ifBlank { root?.packageName?.toString().orEmpty() }
        if (pkg.isBlank()) return mobileErr("尚未捕获到前台窗口信息，稍等一秒后重试")
        val activity = bridge.currentActivity.ifBlank { "-" }
        val title = root?.window?.title?.toString().orEmpty()
        return ToolResultContent(
            "package=$pkg\nactivity=$activity" + if (title.isBlank()) "" else "\ntitle=$title",
        )
    }
}

class MobileReadNotificationsTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_read_notifications",
        description = "读取最近收到的通知与 Toast 文案（进程内缓冲，最多 20 条，新在下）。" +
            "很多应用的操作结果（保存成功/失败原因）只以 Toast 形式出现，操作后可读它确认结果。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("limit", schemaProp("integer", "最多返回条数，缺省 10"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 10
        val items = bridge.takeNotifications(limit)
        if (items.isEmpty()) {
            return ToolResultContent("暂无通知/Toast 记录（只缓冲服务启用后新到的）。")
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        val text = items.joinToString("\n") {
            "· [${fmt.format(Date(it.timestamp))}] ${it.packageName}: ${it.text}"
        }
        return ToolResultContent(text)
    }
}

// Toast 精读口（M2 P1）：只取 Toast 类条目（操作反馈常以 Toast 出现，与通知分流）。
class MobileReadToastTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_read_toast",
        description = "读取最近的 Toast 文案（应用内缓冲，新在下）——很多应用的操作结果" +
            "（保存成功/失败原因/提示）只以 Toast 形式出现；操作后读它确认结果。通知走 mobile_read_notifications。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("limit", schemaProp("integer", "最多返回条数，缺省 5"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        requireService(bridge)?.let { return it }
        val limit = arguments.optInt("limit")?.coerceIn(1, 20) ?: 5
        val items = bridge.takeNotifications(limit, "toast")
        if (items.isEmpty()) {
            return ToolResultContent("暂无 Toast 记录（只缓冲服务启用后新到的）。")
        }
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        return ToolResultContent(
            items.joinToString("\n") {
                "· [${fmt.format(Date(it.timestamp))}] ${it.packageName}: ${it.text}"
            },
        )
    }
}

package com.mine.minechat.core.mobile.tool

import android.content.Intent
import android.net.Uri
import com.mine.minechat.core.domain.tool.MOBILE_TOOL_ID
import com.mine.minechat.core.domain.tool.Tool
import com.mine.minechat.core.domain.tool.ToolCallContext
import com.mine.minechat.core.mobile.MobileBridge
import com.mine.minechat.core.model.ToolDefinition
import com.mine.minechat.core.model.ToolResultContent
import com.mine.minechat.core.model.ToolSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// 系统族三件（M2 P1）：list_apps / get_app_info / open_url —— 走 PackageManager/Intent，
// 不依赖无障碍服务（无障碍未启用也可用）。

class MobileListAppsTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_list_apps",
        description = "列出设备上已安装的可启动应用（应用名 + 包名），可按名称/包名子串过滤。" +
            "用于查找目标应用的包名（配合 mobile_launch_app 打开）。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("filter", schemaProp("string", "按应用名或包名子串过滤（不区分大小写）"))
                put("limit", schemaProp("integer", "最多返回条数，缺省 50"))
            })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        withContext(Dispatchers.IO) {
            val pm = bridge.context().packageManager
            val filter = arguments.optString("filter")
            val limit = arguments.optInt("limit")?.coerceIn(1, 200) ?: 50
            val entries = pm.getInstalledApplications(0)
                .asSequence()
                .map { app -> Triple(app.loadLabel(pm).toString(), app.packageName, app) }
                .filter { (_, pkg, _) -> pm.getLaunchIntentForPackage(pkg) != null }
                .filter { (label, pkg, _) ->
                    filter == null || label.contains(filter, true) || pkg.contains(filter, true)
                }
                .take(limit)
                .toList()
            if (entries.isEmpty()) {
                return@withContext ToolResultContent(
                    if (filter == null) "设备上没有可启动的应用" else "没有匹配「$filter」的应用",
                )
            }
            val lines = entries.joinToString("\n") { (label, pkg, _) -> "· $label（$pkg）" }
            ToolResultContent("可启动应用（最多 $limit 条）：\n$lines")
        }
}

class MobileGetAppInfoTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_get_app_info",
        description = "查一个应用的详细信息：应用名、版本、是否启用、启动 Activity。参数 = 包名。",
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

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent =
        withContext(Dispatchers.IO) {
            val pkg = arguments.optString("package") ?: return@withContext mobileErr("缺少参数 package（应用包名）")
            val pm = bridge.context().packageManager
            val app = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                ?: return@withContext mobileErr("未安装应用「$pkg」（可用 mobile_list_apps 查找）")
            val label = app.loadLabel(pm).toString()
            val version = runCatching { pm.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: "-"
            val launch = pm.getLaunchIntentForPackage(pkg)?.component?.className ?: "-"
            ToolResultContent(
                "应用名：$label\n包名：$pkg\n版本：$version\n启用：${app.enabled}\n启动 Activity：$launch",
            )
        }
}

class MobileOpenUrlTool(private val bridge: MobileBridge) : Tool {

    override val definition = ToolDefinition(
        name = "mobile_open_url",
        description = "用其他应用打开一个链接或深链（http/https 网页、App 自定义 scheme）。" +
            "打开后建议用 mobile_wait_for(package=...) 等目标界面就绪。",
        inputSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("url", schemaProp("string", "链接（http/https 或深链 scheme）"))
            })
            put("required", buildJsonArray { add("url") })
        },
        source = ToolSource.LOCAL,
        group = MOBILE_TOOL_ID,
    )

    override suspend fun invoke(arguments: JsonObject, call: ToolCallContext): ToolResultContent {
        val url = arguments.optString("url") ?: return mobileErr("缺少参数 url（链接）")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            bridge.context().startActivity(intent)
            ToolResultContent("已打开：$url")
        } catch (e: Exception) {
            mobileErr("没有应用能打开「$url」：${e.message ?: "链接可能无效"}")
        }
    }
}

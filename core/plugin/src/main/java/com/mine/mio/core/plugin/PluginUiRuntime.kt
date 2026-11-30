package com.mine.mio.core.plugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import com.mine.mio.core.domain.coroutines.runSuspendCatching

private val UiFnNamePattern = Regex("^[a-zA-Z_$][a-zA-Z0-9_$]{0,63}$")
private val UiResultJson = Json { ignoreUnknownKeys = true }

// 安装预检：确认 ui.entry 真实存在于插件目录内且未通过符号链接越界。
internal fun verifyUiEntryExists(pluginDir: File, entry: String) {
    val root = pluginDir.canonicalFile
    val target = File(root, entry).canonicalFile
    if (!target.path.startsWith(root.path + File.separator) || !target.isFile) {
        throw PluginException("ui.entry 文件不存在或越界：$entry")
    }
}

// 供独立页沙箱按相对路径只读读取插件包内静态资源（严禁穿越、严禁读 .data、停用即拒）。
internal fun resolvePluginUiAsset(plugin: InstalledPlugin?, relativePath: String): File? {
    if (plugin == null || !plugin.enabled || !plugin.uiEnabled || plugin.manifest.ui == null) return null
    val clean = relativePath.trimStart('/').substringBefore('?').substringBefore('#')
    if (clean.isEmpty() || clean.contains('\\') || clean.contains('\u0000')) return null
    val segments = clean.split('/')
    if (segments.any { it.isEmpty() || it == "." || it == ".." || it == PluginManager.DATA_DIR }) return null
    val root = plugin.dir.canonicalFile
    val file = File(root, clean).canonicalFile
    return if (file.path.startsWith(root.path + File.separator) && file.isFile) file else null
}

// 页面桥接唯一入口：将独立页 invoke(fn, args) 转发到该插件自己的 V8 沙箱执行（完全复用既有三档围栏）。
internal suspend fun invokePluginUiAction(
    manager: PluginManager,
    plugin: InstalledPlugin?,
    fn: String,
    args: JsonObject,
): JsonElement {
    if (plugin == null) throw PluginException("插件不存在")
    if (!plugin.enabled) throw PluginException("插件已停用")
    if (plugin.manifest.ui == null || !plugin.uiEnabled) throw PluginException("插件页面未启用")
    if (!UiFnNamePattern.matches(fn)) throw PluginException("非法的页面调用函数名：$fn")
    val engine = manager.requireJsEngine()
    val argsLiteral = PluginJsEngine.jsStringLiteral(args.toString())
    val raw = engine.execute(
        script = plugin.script,
        scriptName = "${plugin.manifest.id}/ui/$fn.js",
        bridges = manager.bridgesFor(plugin.manifest),
        preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
        entryExpression = "Promise.resolve($fn(JSON.parse($argsLiteral))).then(function(__r){ return __r === undefined ? null : JSON.stringify(__r); })",
        timeoutMs = PluginJsEngine.TOOL_TIMEOUT_MS,
    ) ?: return JsonNull
    return runSuspendCatching { UiResultJson.parseToJsonElement(raw) }.getOrElse { JsonPrimitive(raw) }
}

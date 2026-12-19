package com.mine.mio.core.plugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.nio.file.Files
import com.mine.mio.core.domain.coroutines.runSuspendCatching

private val UiFnNamePattern = Regex("^[a-zA-Z_$][a-zA-Z0-9_$]{0,63}$")
private val UiResultJson = Json { ignoreUnknownKeys = true }

// 统一插件包内静态文件安全解析：先拦截路径穿越、.data 与 Windows NTFS 尾随点/空格规避，
// 再以 toRealPath() 解析真实物理路径（穿透符号链接与 Windows NTFS 目录联接）并二次核验不得落入 .data。
private fun resolveSafePluginFile(pluginDir: File, relativePath: String): File? {
    val clean = relativePath.substringBefore('?').substringBefore('#').trim().trimStart('/')
    if (clean.isEmpty() || clean.contains('\\') || clean.contains('\u0000')) return null
    val segments = clean.split('/')
    if (segments.any { seg ->
            seg.isEmpty() ||
                seg == "." ||
                seg == ".." ||
                seg.endsWith('.') ||
                seg.endsWith(' ') ||
                seg.equals(PluginManager.DATA_DIR, ignoreCase = true)
        }
    ) {
        return null
    }
    val rootPath = runCatching { pluginDir.toPath().toRealPath() }.getOrNull() ?: return null
    val filePath = runCatching { rootPath.resolve(clean).toRealPath() }.getOrNull() ?: return null
    if (!filePath.startsWith(rootPath) || filePath == rootPath || !Files.isRegularFile(filePath)) {
        return null
    }
    val relative = rootPath.relativize(filePath)
    for (i in 0 until relative.nameCount) {
        if (relative.getName(i).toString().equals(PluginManager.DATA_DIR, ignoreCase = true)) {
            return null
        }
    }
    return filePath.toFile()
}

// 安装预检：确认 ui.entry 真实存在于插件目录内且未通过符号链接/联接越界或指向 .data。
internal fun verifyUiEntryExists(pluginDir: File, entry: String) {
    if (resolveSafePluginFile(pluginDir, entry) == null) {
        throw PluginException("ui.entry 文件不存在或越界：$entry")
    }
}

// 供独立页沙箱按相对路径只读读取插件包内静态资源（严禁穿越、严禁读 .data、停用即拒）。
internal fun resolvePluginUiAsset(plugin: InstalledPlugin?, relativePath: String): File? {
    if (plugin == null || !plugin.enabled || !plugin.uiEnabled || plugin.manifest.ui == null) return null
    return resolveSafePluginFile(plugin.dir, relativePath)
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

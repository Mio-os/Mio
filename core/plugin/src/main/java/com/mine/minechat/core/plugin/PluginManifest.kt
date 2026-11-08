package com.mine.minechat.core.plugin

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

// 插件安装/管理失败：可读中文失败态（manifest 校验 / 安装门 / 卸载的统一出口）。
class PluginException(message: String) : IllegalStateException(message)

// manifest.json 数据模型（kotlinx-serialization 解析；pages 供 M2 UI Registry 消费）。
@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val permissions: List<String> = emptyList(),
    val tools: List<PluginToolSpec> = emptyList(),
    val pages: List<PluginPageSpec> = emptyList(),
)

// manifest 内单工具声明：name 即 main.js 里的同名函数（JS 契约）。
@Serializable
data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JsonObject = JsonObject(emptyMap()),
)

// manifest 内单页面声明：layout = UI DSL（M2 渲染器消费）。
@Serializable
data class PluginPageSpec(
    val id: String,
    val title: String,
    val layout: JsonObject = JsonObject(emptyMap()),
)

// manifest 解析与校验：id/工具名只收小写字母数字下划线；权限只认已知集合（未知权限 = 拒装，fail-closed）。
object PluginManifestParser {
    private val json = Json { ignoreUnknownKeys = true }
    val KNOWN_PERMISSIONS = setOf(PluginBridges.PERMISSION_HTTP)
    private val NAME_PATTERN = Regex("^[a-z][a-z0-9_]{0,63}$")

    fun parse(text: String): PluginManifest {
        val manifest = try {
            json.decodeFromString<PluginManifest>(text)
        } catch (e: Throwable) {
            throw PluginException("manifest.json 解析失败：${e.message ?: "格式错误"}")
        }
        validate(manifest)
        return manifest
    }

    fun validate(manifest: PluginManifest) {
        if (!NAME_PATTERN.matches(manifest.id)) throw PluginException("插件 id 非法（只收小写字母开头 + 数字/下划线，≤64 字符）：${manifest.id}")
        if (manifest.name.isBlank()) throw PluginException("插件 name 不能为空")
        if (manifest.version.isBlank()) throw PluginException("插件 version 不能为空")
        manifest.permissions.forEach { p ->
            if (p !in KNOWN_PERMISSIONS) throw PluginException("未知权限「$p」——已知权限：${KNOWN_PERMISSIONS.joinToString(" / ")}")
        }
        manifest.tools.forEach { t ->
            if (!NAME_PATTERN.matches(t.name)) throw PluginException("工具名非法（只收小写字母开头 + 数字/下划线）：${t.name}")
            if (t.description.isBlank()) throw PluginException("工具 ${t.name} 缺 description（搜索器靠它检索）")
        }
        val dup = manifest.tools.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) throw PluginException("工具名重复：${dup.joinToString()}")
        val pageIds = manifest.pages.map { it.id }
        if (pageIds.size != pageIds.distinct().size) throw PluginException("页面 id 重复")
    }
}

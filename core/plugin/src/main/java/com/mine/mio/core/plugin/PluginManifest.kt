package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginRuntimeEventTypes
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

// 插件安装/管理失败：可读中文失败态（manifest 校验 / 安装门 / 卸载的统一出口）。
class PluginException(message: String) : IllegalStateException(message)

// 已装插件运行时视图（扫描产物）。
data class InstalledPlugin(
    val manifest: PluginManifest,
    val script: String,
    val enabled: Boolean,
    val dir: File,
    val skillNames: List<String> = emptyList(),
    val uiEnabled: Boolean = true,
)

// 失效/不兼容的残留插件目录（扫描校验失败时显式展示，允许用户一键卸载连同 .data/<id> 一并清理）。
data class BrokenPlugin(
    val id: String,
    val dir: File,
    val reason: String,
)

// 暂存包（zip 导入后、授权安装前的待审视图）；keepSource = 安装后保留源目录（工作环境生成区，重装 = 升级）。
data class StagedPlugin(
    val manifest: PluginManifest,
    val stagingDir: File,
    val keepSource: Boolean = false,
    val skillNames: List<String> = emptyList(),
)

// 生成区候选（AI 在工作环境 /workspace 写完的插件，待用户一键安装）。
data class DevPlugin(
    val manifest: PluginManifest,
    val dir: File,
    val envName: String,
    val skillNames: List<String> = emptyList(),
)

// 已启用插件暴露给技能仓库的随包 skills 目录。
data class PluginSkillDir(
    val pluginId: String,
    val pluginName: String,
    val skillsDir: File,
)

// 插件配置项类型：详情页据此自动渲染表单或实体绑定器（值统一落字符串，运行期由 mio.config 读取）。
@Serializable
enum class PluginSettingType {
    @SerialName("text")
    TEXT,

    @SerialName("secret")
    SECRET,

    @SerialName("boolean")
    BOOLEAN,

    @SerialName("select")
    SELECT,

    @SerialName("assistant")
    ASSISTANT,

    @SerialName("session")
    SESSION,
}

// 插件配置项声明：只放需要用户填写的真实输入项，不暴露开发者内部开关。
@Serializable
data class PluginSettingSpec(
    val key: String,
    val label: String = "",
    val type: PluginSettingType = PluginSettingType.TEXT,
    val description: String = "",
    val required: Boolean = false,
    val default: String = "",
    val options: List<String> = emptyList(),
) {
    val displayLabel: String get() = label.ifBlank { key }
}

// 通用后台运行声明：仅定义启动初始化、周期轮询与宿主事件回调，不绑定任何具体业务规则。
@Serializable
data class PluginRuntimeSpec(
    val onStart: String? = null,
    val onPoll: String? = null,
    val pollIntervalMs: Long = 3_000L,
    val onEvent: String? = null,
    val events: List<String> = emptyList(),
)

// 独立层级页声明：可选；entry 仅限插件包内相对路径（如 "ui/index.html"），页面零直接权限，通过 mioBridge 调 main.js。
@Serializable
data class PluginUiSpec(
    val title: String = "",
    val entry: String = "ui/index.html",
)

// manifest.json 数据模型（kotlinx-serialization 解析；未知键由 ignoreUnknownKeys 静默容忍）。
@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val permissions: List<String> = emptyList(),
    val settings: List<PluginSettingSpec> = emptyList(),
    val tools: List<PluginToolSpec> = emptyList(),
    val runtime: PluginRuntimeSpec? = null,
    val ui: PluginUiSpec? = null,
)

// manifest 内单工具声明：name 即 main.js 里的同名函数（仅在需要向大模型暴露工具时声明）。
@Serializable
data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JsonObject = JsonObject(emptyMap()),
)

// manifest 解析与校验：id/工具名/配置键只收小写字母数字下划线；权限只认已知集合（未知权限 = 拒装，fail-closed）。
object PluginManifestParser {
    private val json = Json { ignoreUnknownKeys = true }
    val KNOWN_PERMISSIONS: Set<String> = PluginPermission.KNOWN_KEYS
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
        if (!NAME_PATTERN.matches(manifest.id)) {
            throw PluginException("插件 id 非法（只收小写字母开头 + 数字/下划线，≤64 字符）：${manifest.id}")
        }
        if (manifest.name.isBlank()) throw PluginException("插件 name 不能为空")
        if (manifest.version.isBlank()) throw PluginException("插件 version 不能为空")
        manifest.permissions.forEach { p ->
            if (p !in KNOWN_PERMISSIONS) {
                throw PluginException("未知权限「$p」——已知权限：${KNOWN_PERMISSIONS.sorted().joinToString(" / ")}")
            }
        }
        validateSettings(manifest.settings)
        validateTools(manifest.tools)
        manifest.runtime?.let { validateRuntime(manifest.permissions, it) }
        manifest.ui?.let(::validateUi)
    }

    private fun validateUi(ui: PluginUiSpec) {
        val entry = ui.entry.trim()
        if (entry.isEmpty()) throw PluginException("ui.entry 不能为空")
        if (entry.startsWith("/") || entry.contains("\\") || entry.any { it.code < 0x20 }) {
            throw PluginException("ui.entry 必须是插件包内相对路径（如 ui/index.html）：$entry")
        }
        val segments = entry.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it == PluginManager.DATA_DIR }) {
            throw PluginException("ui.entry 包含非法路径段：$entry")
        }
    }

    private fun validateSettings(settings: List<PluginSettingSpec>) {
        settings.forEach { s ->
            if (!NAME_PATTERN.matches(s.key)) {
                throw PluginException("配置项 key 非法（只收小写字母开头 + 数字/下划线）：${s.key}")
            }
            if (s.type == PluginSettingType.SELECT && s.options.isEmpty()) {
                throw PluginException("配置项 ${s.key} 类型为 select，但缺少 options 候选项")
            }
        }
        val dup = settings.groupBy { it.key }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) throw PluginException("配置项 key 重复：${dup.joinToString()}")
    }

    private fun validateTools(tools: List<PluginToolSpec>) {
        tools.forEach { t ->
            if (!NAME_PATTERN.matches(t.name)) {
                throw PluginException("工具名非法（只收小写字母开头 + 数字/下划线）：${t.name}")
            }
            if (t.description.isBlank()) {
                throw PluginException("工具 ${t.name} 缺 description（搜索器靠它检索）")
            }
        }
        val dup = tools.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) throw PluginException("工具名重复：${dup.joinToString()}")
    }

    private fun validateRuntime(permissions: List<String>, rt: PluginRuntimeSpec) {
        if (PluginPermission.RUNTIME.key !in permissions) {
            throw PluginException("声明 runtime 必须在 permissions 中包含 \"${PluginPermission.RUNTIME.key}\"")
        }
        val hooks = listOfNotNull(
            rt.onStart?.takeIf { it.isNotBlank() }?.let { "onStart" to it },
            rt.onPoll?.takeIf { it.isNotBlank() }?.let { "onPoll" to it },
            rt.onEvent?.takeIf { it.isNotBlank() }?.let { "onEvent" to it },
        )
        if (hooks.isEmpty()) {
            throw PluginException("runtime 至少须声明 onStart / onPoll / onEvent 之一")
        }
        hooks.forEach { (field, fn) ->
            if (!NAME_PATTERN.matches(fn)) {
                throw PluginException("runtime.$field 函数名非法（只收小写字母开头 + 数字/下划线）：$fn")
            }
        }
        if (!rt.onPoll.isNullOrBlank() && rt.pollIntervalMs < 500L) {
            throw PluginException("runtime.pollIntervalMs 不能小于 500ms")
        }
        rt.events.forEach { ev ->
            if (ev !in PluginRuntimeEventTypes.ALL) {
                throw PluginException("未知 runtime 事件「$ev」——支持：${PluginRuntimeEventTypes.ALL.sorted().joinToString(" / ")}")
            }
        }
        if (rt.events.isNotEmpty() && rt.onEvent.isNullOrBlank()) {
            throw PluginException("runtime 声明了 events 订阅，但缺少 onEvent 回调函数")
        }
        if (rt.events.any { it in PluginRuntimeEventTypes.WS_EVENTS } && PluginPermission.WEBSOCKET.key !in permissions) {
            throw PluginException("订阅 ws.* 事件必须在 permissions 中包含 \"${PluginPermission.WEBSOCKET.key}\"")
        }
    }
}

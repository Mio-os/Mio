package com.mine.mio.core.plugin

import com.mine.mio.core.domain.attachment.LocalPathSecurity
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PluginSignalEvents
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

// 插件安装/管理失败：可读中文失败态（manifest 校验 / 安装门 / 卸载的统一出口）。
class PluginException(message: String) : IllegalStateException(message)

private val SAFE_PLUGIN_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,128}$")
private val RESERVED_PLUGIN_ROOT_FILES = setOf("state.json", "enabled.json", "ui_enabled.json")
private const val PLUGIN_DATA_DIR = ".data"
private const val PLUGIN_MAX_HOOK_TIMEOUT_MS = 120_000L
private const val PLUGIN_TOOL_TIMEOUT_MS = 65_000L

// 对齐 Rust `mio-plugin/src/store_fs.rs:validate_plugin_id`：
// 严格拦截空白、超长、首尾点/空格、`.`/`..`、路径分隔符、冒号、NUL/控制字符、`.data`/`.staging`、
// 插件根目录保留元数据文件（state.json / enabled.json / ui_enabled.json / *.installing）、Windows 保留设备名与非法字符集。
fun validatePluginId(id: String): String {
    val lower = id.lowercase()
    if (id.isBlank() ||
        id.length > 128 ||
        id != id.trim() ||
        id == "." ||
        id == ".." ||
        id.startsWith('.') ||
        id.endsWith('.') ||
        id.contains("..") ||
        id.contains('/') ||
        id.contains('\\') ||
        id.contains(':') ||
        id.contains('\u0000') ||
        id.any { it.code < 0x20 || it.code == 0x7F } ||
        id.equals(PLUGIN_DATA_DIR, ignoreCase = true) ||
        id.equals(".staging", ignoreCase = true) ||
        lower in RESERVED_PLUGIN_ROOT_FILES ||
        lower.endsWith(".installing") ||
        !SAFE_PLUGIN_ID_REGEX.matches(id) ||
        !LocalPathSecurity.isValidDirectoryEntryName(id)
    ) {
        throw PluginException("非法插件 ID：$id")
    }
    return id
}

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
    val risk: PluginRiskReport = PluginRiskClassifier.classify(manifest),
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

// 插件可挂载的 Agent 运行时钩子事件集合（与 PluginSignalEvents 单一真相源严格同源）。
object PluginHookEvents {
    const val TURN_BEFORE = PluginSignalEvents.TURN_BEFORE
    const val TURN_STOPPING = PluginSignalEvents.TURN_STOPPING
    const val TURN_AFTER = PluginSignalEvents.TURN_AFTER
    const val TURN_COMMITTED = PluginSignalEvents.TURN_COMMITTED
    const val TURN_ERROR = PluginSignalEvents.TURN_ERROR
    const val TURN_SETTLED = PluginSignalEvents.TURN_SETTLED

    const val STEP_BEFORE = PluginSignalEvents.STEP_BEFORE
    const val STEP_AFTER = PluginSignalEvents.STEP_AFTER
    const val REQUEST_BEFORE = PluginSignalEvents.REQUEST_BEFORE
    const val REQUEST_AFTER = PluginSignalEvents.REQUEST_AFTER
    const val REQUEST_ERROR = PluginSignalEvents.REQUEST_ERROR
    const val TOOL_BEFORE = PluginSignalEvents.TOOL_BEFORE
    const val TOOL_AFTER = PluginSignalEvents.TOOL_AFTER
    const val TOOL_ADDITIONAL_CONTEXT = PluginSignalEvents.TOOL_ADDITIONAL_CONTEXT
    const val TOOL_ERROR = PluginSignalEvents.TOOL_ERROR
    const val PERMISSION_REQUEST = PluginSignalEvents.PERMISSION_REQUEST
    const val COMPACT_BEFORE = PluginSignalEvents.COMPACT_BEFORE
    const val COMPACT_ERROR = PluginSignalEvents.COMPACT_ERROR

    const val SUBAGENT_START = PluginSignalEvents.SUBAGENT_START
    const val SUBAGENT_END = PluginSignalEvents.SUBAGENT_END

    const val SESSION_EVENT = PluginSignalEvents.SESSION_EVENT
    const val SESSION_STARTUP = PluginSignalEvents.SESSION_STARTUP
    const val SESSION_RESUME = PluginSignalEvents.SESSION_RESUME
    const val SESSION_COMPACT = PluginSignalEvents.SESSION_COMPACT
    const val SESSION_DELETED = PluginSignalEvents.SESSION_DELETED

    const val PROMPT_CONTRIBUTE = PluginSignalEvents.PROMPT_CONTRIBUTE
    const val PROMPT_TRANSFORM = PluginSignalEvents.PROMPT_TRANSFORM
    const val PROMPT_PREFIX_REVISION = PluginSignalEvents.PROMPT_PREFIX_REVISION
    const val PROMPT_MACROS = PluginSignalEvents.PROMPT_MACROS

    val TURN_EVENTS: Set<String> = PluginSignalEvents.TURN_EVENTS
    val STEP_TOOL_EVENTS: Set<String> = PluginSignalEvents.STEP_TOOL_EVENTS
    val SUBAGENT_EVENTS: Set<String> = PluginSignalEvents.SUBAGENT_EVENTS
    val SESSION_EVENTS: Set<String> = PluginSignalEvents.SESSION_HOOK_EVENTS
    val PROMPT_EVENTS: Set<String> = PluginSignalEvents.PROMPT_EVENTS
    val MACRO_EVENTS: Set<String> = PluginSignalEvents.MACRO_EVENTS
    val ALL: Set<String> = PluginSignalEvents.HOOK_EVENTS

    fun isCustomEvent(event: String): Boolean = PluginSignalEvents.isCustomEvent(event)

    fun isSupported(event: String): Boolean = PluginSignalEvents.isSupportedHookEvent(event)
}

// Agent 运行时钩子声明：把 main.js 函数挂到 TurnPipelineRegistry 对应插入点（需声明 "agent.hooks" 高敏权限）。
// attachment 支持 global（默认全局生效）/ opt_in（按助手/会话 enabledHooks 按需挂载并按列表顺序执行）。
// scope 支持 global（默认）/ assistant / session；非 global 时 scopeId 必填。
@Serializable
data class PluginHookSpec(
    val event: String,
    val handler: String,
    val priority: Int = 200,
    val matcher: String? = null,
    val onError: String = "allow",
    val timeoutMs: Long? = null,
    val scope: String = "global",
    val scopeId: String? = null,
    val attachment: String = "global",
    val label: String = "",
)

// 声明式 Slash 命令（P1-4 纯 JVM 轻量扩展契约）：用户输入 /name [args] 时调度至 main.js 的 handler 函数。
@Serializable
data class PluginCommandSpec(
    val name: String,
    val description: String = "",
    val handler: String,
)

// manifest.json / Agent Plugins 1.0.0 plugin.json 数据模型（未知键由 ignoreUnknownKeys 静默容忍）。
@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val schema: String? = null,
    val entry: String = "",
    val hasMioExtension: Boolean = true,
    val mcpServers: List<com.mine.mio.core.model.McpServer> = emptyList(),
    val permissions: List<String> = emptyList(),
    val settings: List<PluginSettingSpec> = emptyList(),
    val tools: List<PluginToolSpec> = emptyList(),
    val runtime: PluginRuntimeSpec? = null,
    val hooks: List<PluginHookSpec> = emptyList(),
    val commands: List<PluginCommandSpec> = emptyList(),
    val ui: PluginUiSpec? = null,
)

// manifest 内单工具声明：name 即 main.js 里的同名函数（仅在需要向大模型暴露工具时声明）。
// 可选声明 access（read / change）、executionMode（auto / parallel / sequential）与 timeoutMs，对齐内置工具元数据。
@Serializable
data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JsonObject = JsonObject(emptyMap()),
    val access: String? = null,
    val executionMode: String? = null,
    val timeoutMs: Long? = null,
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
            if (PluginPermission.fromKey(p) == null) {
                throw PluginException("未知权限「$p」——已知权限：${KNOWN_PERMISSIONS.sorted().joinToString(" / ")}")
            }
        }
        validateSettings(manifest.settings)
        validateTools(manifest.tools)
        manifest.runtime?.let { validateRuntime(manifest.permissions, it) }
        if (manifest.hooks.isNotEmpty()) validateHooks(manifest.permissions, manifest.hooks)
        if (manifest.commands.isNotEmpty()) validateCommands(manifest.commands)
        manifest.ui?.let(::validateUi)
    }

    private fun validateCommands(commands: List<PluginCommandSpec>) {
        commands.forEach { cmd ->
            if (!NAME_PATTERN.matches(cmd.name)) {
                throw PluginException("命令名非法（只收小写字母开头 + 数字/下划线，≤64 字符）：${cmd.name}")
            }
            if (!NAME_PATTERN.matches(cmd.handler)) {
                throw PluginException("commands.handler 函数名非法：${cmd.handler}")
            }
        }
        val dup = commands.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) throw PluginException("命令名重复：${dup.joinToString()}")
    }

    private fun validateHooks(permissions: List<String>, hooks: List<PluginHookSpec>) {
        if (PluginPermission.AGENT_HOOKS.key !in permissions) {
            throw PluginException("声明 hooks 必须在 permissions 中包含 \"${PluginPermission.AGENT_HOOKS.key}\"")
        }
        hooks.forEach { h ->
            if (!PluginHookEvents.isSupported(h.event)) {
                throw PluginException("未知运行时钩子事件「${h.event}」——支持内置事件或 custom.* 自定义事件")
            }
            if (!NAME_PATTERN.matches(h.handler)) {
                throw PluginException("hooks.handler 函数名非法（只收小写字母开头 + 数字/下划线）：${h.handler}")
            }
            if (h.onError != "allow" && h.onError != "deny") {
                throw PluginException("hooks.onError 仅支持 allow 或 deny：${h.onError}")
            }
            if (h.attachment !in setOf("global", "opt_in")) {
                throw PluginException("hooks.attachment 仅支持 global 或 opt_in：${h.attachment}")
            }
            if (h.scope !in setOf("global", "assistant", "session")) {
                throw PluginException("hooks.scope 仅支持 global / assistant / session：${h.scope}")
            }
            if (h.scope != "global" && h.scopeId.isNullOrBlank()) {
                throw PluginException("hooks.scope=${h.scope} 时必须提供非空 scopeId")
            }
            h.timeoutMs?.let { t ->
                if (t < 500L || t > PLUGIN_MAX_HOOK_TIMEOUT_MS) {
                    throw PluginException("hooks.timeoutMs 须在 500..${PLUGIN_MAX_HOOK_TIMEOUT_MS}ms 之间：$t")
                }
            }
            h.matcher?.trim()?.takeIf { it.isNotEmpty() && it != "*" }?.let { raw ->
                try {
                    Regex(raw)
                } catch (e: Throwable) {
                    throw PluginException("hooks.matcher 正则非法「$raw」：${e.message}")
                }
            }
        }
    }

    private fun validateUi(ui: PluginUiSpec) {
        val entry = ui.entry.trim()
        if (entry.isEmpty()) throw PluginException("ui.entry 不能为空")
        if (entry.startsWith("/") || entry.contains("\\") || entry.any { it.code < 0x20 }) {
            throw PluginException("ui.entry 必须是插件包内相对路径（如 ui/index.html）：$entry")
        }
        val segments = entry.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || it == PLUGIN_DATA_DIR }) {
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
            t.access?.let { a ->
                if (a !in setOf("read", "change")) {
                    throw PluginException("工具 ${t.name} 的 access 仅支持 read 或 change：$a")
                }
            }
            t.executionMode?.let { mode ->
                if (mode !in setOf("auto", "parallel", "sequential")) {
                    throw PluginException("工具 ${t.name} 的 executionMode 仅支持 auto / parallel / sequential：$mode")
                }
            }
            t.timeoutMs?.let { timeout ->
                if (timeout < 500L || timeout > PLUGIN_TOOL_TIMEOUT_MS) {
                    throw PluginException("工具 ${t.name} 的 timeoutMs 须在 500..${PLUGIN_TOOL_TIMEOUT_MS}ms 之间：$timeout")
                }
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
            if (!PluginSignalEvents.isSupportedRuntimeSubscription(ev)) {
                throw PluginException("未知 runtime 事件订阅「$ev」——支持标准信号灯、前缀通配（如 turn.* / *）或 custom.* 自定义事件")
            }
        }
        if (rt.events.isNotEmpty() && rt.onEvent.isNullOrBlank()) {
            throw PluginException("runtime 声明了 events 订阅，但缺少 onEvent 回调函数")
        }
        if (rt.events.any { PluginSignalEvents.requiresWebSocketPermission(it) } && PluginPermission.WEBSOCKET.key !in permissions) {
            throw PluginException("订阅 ws.* 事件必须在 permissions 中包含 \"${PluginPermission.WEBSOCKET.key}\"")
        }
    }
}

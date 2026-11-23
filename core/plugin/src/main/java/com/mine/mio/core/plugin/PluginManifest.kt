package com.mine.mio.core.plugin

import com.mine.mio.core.domain.tool.ChannelGroupTrigger
import com.mine.mio.core.domain.tool.ChannelScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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

// 插件配置项声明：供详情页渲染配置/密钥/绑定表单，并在运行期提供默认值兜底。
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

// 通道声明（P2 公共契约）：声明 poll/send 回调、默认上下文隔离粒度与群聊触发策略。
@Serializable
data class PluginChannelSpec(
    val poll: String,
    val send: String,
    val pollIntervalMs: Long = 3_000L,
    val defaultScope: ChannelScope = ChannelScope.PER_CHAT,
    val defaultGroupTrigger: ChannelGroupTrigger = ChannelGroupTrigger.MENTION,
    val historyLimit: Int = 50,
    val keywords: List<String> = emptyList(),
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
    val channel: PluginChannelSpec? = null,
)

// manifest 内单工具声明：name 即 main.js 里的同名函数（JS 契约）。
@Serializable
data class PluginToolSpec(
    val name: String,
    val description: String,
    val inputSchema: JsonObject = JsonObject(emptyMap()),
)

// manifest 解析与校验：id/工具名/配置键只收小写字母数字下划线；权限只认已知集合（未知权限 = 拒装，fail-closed）。
object PluginManifestParser {
    private val json = Json { ignoreUnknownKeys = true }
    val KNOWN_PERMISSIONS = setOf(PluginBridges.PERMISSION_HTTP, PluginBridges.PERMISSION_CHANNEL)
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
                throw PluginException("未知权限「$p」——已知权限：${KNOWN_PERMISSIONS.joinToString(" / ")}")
            }
        }
        manifest.settings.forEach { s ->
            if (!NAME_PATTERN.matches(s.key)) {
                throw PluginException("配置项 key 非法（只收小写字母开头 + 数字/下划线）：${s.key}")
            }
            if (s.type == PluginSettingType.SELECT && s.options.isEmpty()) {
                throw PluginException("配置项 ${s.key} 类型为 select，但缺少 options 候选项")
            }
        }
        val dupSettings = manifest.settings.groupBy { it.key }.filterValues { it.size > 1 }.keys
        if (dupSettings.isNotEmpty()) throw PluginException("配置项 key 重复：${dupSettings.joinToString()}")

        manifest.tools.forEach { t ->
            if (!NAME_PATTERN.matches(t.name)) {
                throw PluginException("工具名非法（只收小写字母开头 + 数字/下划线）：${t.name}")
            }
            if (t.description.isBlank()) {
                throw PluginException("工具 ${t.name} 缺 description（搜索器靠它检索）")
            }
        }
        val dup = manifest.tools.groupBy { it.name }.filterValues { it.size > 1 }.keys
        if (dup.isNotEmpty()) throw PluginException("工具名重复：${dup.joinToString()}")

        manifest.channel?.let { ch ->
            if (PluginBridges.PERMISSION_CHANNEL !in manifest.permissions) {
                throw PluginException("声明 channel 必须在 permissions 中包含 \"${PluginBridges.PERMISSION_CHANNEL}\"")
            }
            if (!NAME_PATTERN.matches(ch.poll)) {
                throw PluginException("通道 poll 函数名非法（只收小写字母开头 + 数字/下划线）：${ch.poll}")
            }
            if (!NAME_PATTERN.matches(ch.send)) {
                throw PluginException("通道 send 函数名非法（只收小写字母开头 + 数字/下划线）：${ch.send}")
            }
            if (ch.pollIntervalMs < 500L) {
                throw PluginException("通道 pollIntervalMs 不能小于 500ms")
            }
            if (ch.historyLimit !in 0..200) {
                throw PluginException("通道 historyLimit 必须在 0..200 之间")
            }
        }
    }
}

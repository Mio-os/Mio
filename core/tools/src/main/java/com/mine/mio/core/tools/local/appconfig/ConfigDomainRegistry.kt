package com.mine.mio.core.tools.local.appconfig

import com.mine.mio.core.model.ToolResultContent

/** 配置域注册表：统一路由、目录与说明书渲染，以及写错字段时的自纠提示。 */
internal class ConfigDomainRegistry(handlers: List<ConfigDomainHandler>) {
    private val byId: Map<String, ConfigDomainHandler> = linkedMapOf<String, ConfigDomainHandler>().apply {
        handlers.forEach { h ->
            require(h.domain !in this) { "重复注册配置域：${h.domain}" }
            this[h.domain] = h
        }
    }

    val domainIds: List<String> get() = byId.keys.toList()

    fun find(domain: String?): ConfigDomainHandler? =
        domain?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let(byId::get)

    fun unknownDomainError(domain: String?): ToolResultContent {
        val name = domain?.trim().orEmpty().ifBlank { "（空）" }
        return errResult("未知配置域：$name。可用域：${domainIds.joinToString(", ")}。调用 config_schema 可查看总目录。")
    }

    fun renderCatalog(): String = buildString {
        appendLine("可用配置域共 ${byId.size} 个（写前请先调用 config_schema(domain) 确认精确字段，或 config_get 查现值与 ID）：")
        byId.values.forEach { h ->
            val ops = h.supportedOps.joinToString("/") { it.name.lowercase() }
            val kind = if (h.singleton) "单态" else "集合"
            appendLine("· ${h.domain}｜${h.label}｜$kind｜[$ops]｜${h.summary}")
        }
        appendLine()
        append("安全边界：会话权限档位与插件安装围栏不可通过本工具修改；所有密钥字段只写不读（查询恒脱敏，patch 省略时保留原值）。")
    }

    fun renderSchema(h: ConfigDomainHandler): String = buildString {
        val ops = h.supportedOps.joinToString(", ") { it.name.lowercase() }
        appendLine("配置域：${h.domain}（${h.label}）")
        appendLine("形态：${if (h.singleton) "单态配置" else "集合资源"}｜支持动作：$ops")
        if (h.parentLabel != null) appendLine("父级标识（parent_id）：${h.parentLabel}")
        appendLine("说明：${h.summary}")
        if (h.fields.isNotEmpty()) {
            appendLine("字段定义（共 ${h.fields.size} 项）：")
            h.fields.forEach { appendLine(it.renderLine()) }
        }
        if (h.notes.isNotEmpty()) {
            appendLine("注意事项：")
            h.notes.forEach { appendLine("· $it") }
        }
        if (!h.createExample.isNullOrBlank()) {
            appendLine("示例：${h.createExample}")
        }
    }

    /** 写错字段时把该域全部合法字段名附回给模型，避免死循环重试。 */
    fun unknownKeysHint(h: ConfigDomainHandler, unknown: List<String>, forCreate: Boolean = false): String {
        val allowed = h.fields
            .filter { forCreate || it.writableOnPatch }
            .joinToString(", ") { it.name }
        return "未知或不可写字段：${unknown.joinToString(", ")}。`${h.domain}` 合法字段：$allowed"
    }
}

package com.mine.mio.core.domain.lifecycle

// 钩子作用域（对齐 DsHerness ScopedLayers）：全局、单助手、单会话、单次运行或按需挂载隔离，销毁即自动卸载。
sealed interface HookScope {
    data object Global : HookScope
    data class Assistant(val assistantId: String) : HookScope
    data class Session(val sessionId: String) : HookScope
    data class Run(val runId: String) : HookScope
    // 按需挂载（P1-4）：仅当会话/助手配置 enabledHooks 包含 key（"pluginId:handler"）或 pluginId 时生效，并按列表顺序执行。
    data class OptIn(val key: String, val pluginId: String) : HookScope

    fun matches(
        sessionId: String? = null,
        assistantId: String? = null,
        runId: String? = null,
        enabledHooks: List<String> = emptyList(),
    ): Boolean = when (this) {
        Global -> true
        is Assistant -> assistantId != null && this.assistantId == assistantId
        is Session -> sessionId != null && this.sessionId == sessionId
        is Run -> runId != null && this.runId == runId
        is OptIn -> enabledHooks.any { it == key || it == pluginId }
    }

    // 返回 OptIn 钩子在 enabledHooks 中的首位匹配索引（精确 key 优先于 pluginId 整包匹配）；非 OptIn 返回 0。
    fun optInOrderIndex(enabledHooks: List<String>): Int = when (this) {
        is OptIn -> {
            val exact = enabledHooks.indexOf(key)
            if (exact >= 0) exact else enabledHooks.indexOf(pluginId).takeIf { it >= 0 } ?: Int.MAX_VALUE
        }
        else -> 0
    }
}

// 钩子匹配器（对齐 ZCode HookMatcher）：空或 * 全匹配；纯名称/竖线按精确列表匹配；其余按正则匹配（非法正则返回 false）。
object HookMatcher {
    private val exactPattern = Regex("^[a-zA-Z0-9_|:-]+$")

    fun matches(value: String?, pattern: String?): Boolean {
        val raw = pattern?.trim()
        if (raw.isNullOrEmpty() || raw == "*") return true
        val target = value?.trim().orEmpty()
        if (target.isEmpty()) return false
        if (exactPattern.matches(raw)) {
            return raw.split('|').any { it == target }
        }
        return runCatching { Regex(raw).containsMatchIn(target) }.getOrDefault(false)
    }
}

// 工具前置钩子抛错时的处置策略（对齐 ZCode onError）：ALLOW 放行记账，DENY 失败闭环阻断。
enum class HookErrorPolicy { ALLOW, DENY }

// 钩子执行模式（对齐 ZCode foreground / async background）。
enum class HookExecutionMode { FOREGROUND, BACKGROUND }

// 钩子单次执行的终态分类（供会话日志持久审计）。
enum class HookOutcome { COMPLETED, BLOCKED, FAILED, SKIPPED }

// 钩子单次执行的耐久审计事实：由运行时写入 session-log，重连与历史回放不丢失。
data class HookExecutionRecord(
    val hookId: String,
    val event: String,
    val outcome: HookOutcome,
    val durationMs: Long,
    val detail: String? = null,
    val sessionId: String? = null,
    val runId: String? = null,
)

// 已注册的按需挂载（OptIn）钩子元数据视图，供配置索引工具只读列出。
data class RegisteredOptInHook(
    val key: String,
    val pluginId: String,
    val phases: List<String>,
)

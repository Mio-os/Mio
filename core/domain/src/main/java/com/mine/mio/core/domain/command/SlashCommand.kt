package com.mine.mio.core.domain.command

import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext

// 统一斜杠命令来源（内置 / 插件 / 技能）。
enum class SlashCommandSource {
    BUILTIN,
    PLUGIN,
    SKILL,
}

// 斜杠命令执行上下文：覆盖当前会话、助手、模型、参数与可选轮次上下文。
data class SlashCommandContext(
    val sessionId: String,
    val assistantId: String = "",
    val modelId: String = "",
    val args: String = "",
    val rawInput: String = "",
    val turn: TurnLifecycleContext? = null,
)

// 斜杠命令执行结果：
// - Reply：直接短路主循环产出文本回复，零模型 Token 消耗；
// - ExpandPrompt：展开/改写用户输入并追加本轮前置提示词，继续进入模型回合；
// - Pass：不拦截，原样交由模型处理。
sealed interface SlashCommandResult {
    data class Reply(val text: String) : SlashCommandResult
    data class ExpandPrompt(
        val inputText: String,
        val promptAdditions: List<String> = emptyList(),
    ) : SlashCommandResult
    data object Pass : SlashCommandResult
}

// 统一斜杠命令注册项。
data class SlashCommand(
    val name: String,
    val description: String = "",
    val usage: String = "",
    val source: SlashCommandSource,
    val ownerId: String = "",
    val execute: suspend (SlashCommandContext) -> SlashCommandResult,
)

// 热注销句柄。
fun interface SlashCommandRegistration {
    fun unregister()
}

// 动态命令提供者（用于 Skill 目录等按需解析的命令源，无需重启动态生效）。
interface DynamicSlashCommandProvider {
    suspend fun listCommands(): List<SlashCommand>
    suspend fun findCommand(name: String): SlashCommand? =
        listCommands().firstOrNull { it.name.equals(name, ignoreCase = true) }
}

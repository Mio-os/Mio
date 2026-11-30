package com.mine.mio.core.domain.command

import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnLifecycleContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.RunSource
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException

// 统一斜杠命令调度钩子（priority = 10，挂在 turn.before 最前排）：
// 仅当用户输入首词精确命中 SlashCommandRegistry 已注册命令时才拦截，未注册命令或文件路径原样 PASS。
class SlashCommandTurnHook(
    private val registryProvider: () -> SlashCommandRegistry,
) : TurnLifecycleHook {

    constructor(registry: SlashCommandRegistry) : this({ registry })

    override val id: String = HOOK_ID
    override val priority: Int = DEFAULT_PRIORITY

    override fun appliesTo(context: TurnLifecycleContext): Boolean {
        if (context.identity.runSource == RunSource.SUBAGENT) return false
        val raw = extractText(context.input).trimStart()
        return raw.startsWith('/')
    }

    override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
        val turn = context.turn
        val rawText = extractText(turn.input)
        val parsed = SlashCommandRegistry.parseSlashInput(rawText) ?: return TurnBeforeResult.PASS
        val (name, args) = parsed
        val command = registryProvider().resolve(name) ?: return TurnBeforeResult.PASS
        val cmdCtx = SlashCommandContext(
            sessionId = turn.sessionId,
            assistantId = turn.assistant.id.orEmpty(),
            modelId = turn.modelId,
            args = args,
            rawInput = rawText,
            turn = turn,
        )
        val result = try {
            command.execute(cmdCtx)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            MineLog.w("SlashCommand", "命令 /$name 执行异常", t as? Exception)
            SlashCommandResult.Reply("命令 `/$name` 执行失败：${t.message ?: t::class.simpleName}")
        }
        return when (result) {
            is SlashCommandResult.Reply -> TurnBeforeResult.ShortCircuit(
                reply = listOf(ChatMessagePart.Text(result.text)),
            )
            is SlashCommandResult.ExpandPrompt -> TurnBeforeResult.Continue(
                promptAdditions = result.promptAdditions,
                overrideInputText = result.inputText.takeIf { it.isNotBlank() },
            )
            SlashCommandResult.Pass -> TurnBeforeResult.PASS
        }
    }

    private fun extractText(parts: List<ChatMessagePart>): String =
        parts.filterIsInstance<ChatMessagePart.Text>().joinToString("\n") { it.content }

    companion object {
        const val HOOK_ID = "builtin.slash_command"
        const val DEFAULT_PRIORITY = 10
    }
}

package com.mine.minechat.core.domain.prompt.regex

import com.mine.minechat.core.domain.prompt.pipeline.PipelineRegexRouting
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexPlacement
import com.mine.minechat.core.model.RegexScript

// 显示端正则通道：库永远存原文，渲染前经此换肤；产物不落库、不进 prompt 管线。
// ST 显示变换（messageFormatting）的对等实现，宏求值经 [macroEval] 钩子注入。
object DisplayRegexTransformer {

    private val engine = RegexEngine()

    // 装配面：进程级慢名单持久化注入；进程内只调一次，不调 = 名单仅进程级。
    fun installSlowScriptStore(store: SlowScriptStore) {
        SlowScriptRegistry.install(store.load()) { keys -> store.save(keys) }
    }

    // 慢名单持久化契约（feature/chat 以 SP 实现）。
    interface SlowScriptStore {
        // 进程装配期同步读。
        fun load(): Set<String>

        // 记名后回调（罕见事件）。
        fun save(keys: Set<String>)
    }

    // 渲染前临时变换一条消息的 parts（Text/Thinking 换肤，其余原样）；无脚本/无变化 → 原实例返回。
    fun transformParts(
        role: ChatRole,
        parts: List<ChatMessagePart>,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): List<ChatMessagePart> {
        if (scripts.isEmpty()) return parts
        return parts.map { part -> transformPart(role, part, depth, scripts, macroEval) }
    }

    // [transformParts] 的单 part 形态，供消费侧逐 part 记忆化复用；纯函数，无变化返回原实例。
    fun transformPart(
        role: ChatRole,
        part: ChatMessagePart,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): ChatMessagePart = transformPartResult(role, part, depth, scripts, macroEval).part

    // [transformPart] 的带可缓存性形态（快照层消费）：
    // 仅总耗时停链（时序依赖）判不可缓存，其余停链皆可缓存。
    fun transformPartResult(
        role: ChatRole,
        part: ChatMessagePart,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): PartTransformResult {
        if (scripts.isEmpty()) return PartTransformResult(part, cacheable = true)
        return when (part) {
            is ChatMessagePart.Text -> withTransformed(
                part, part.content,
                if (role == ChatRole.User) RegexPlacement.USER_INPUT else RegexPlacement.AI_OUTPUT,
                depth, scripts, macroEval,
            ) { part.copy(content = it) }
            is ChatMessagePart.Thinking -> withTransformed(
                part, part.content, RegexPlacement.REASONING, depth, scripts, macroEval,
            ) { part.copy(content = it) }
            else -> PartTransformResult(part, cacheable = true)
        }
    }

    // 跑显示语境脚本；无变化返回原 part。预算在环：超限即停并返回已得产物，防病态正则挂死线程。
    private fun withTransformed(
        part: ChatMessagePart,
        content: String,
        kind: RegexPlacement,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)?,
        copy: (String) -> ChatMessagePart,
    ): PartTransformResult {
        val applicable = scripts.filter { PipelineRegexRouting.displayApplies(it, kind, depth) }
        if (applicable.isEmpty()) return PartTransformResult(part, cacheable = true)
        val result = engine.run(content, applicable, macroEval = macroEval, budget = RegexRunBudget.Display)
        val out = result.text
        // 总耗时停链 = 时序依赖产物，不可缓存
        val cacheable = !result.applied.any { it.why == WHY_BUDGET_TOTAL }
        return PartTransformResult(if (out == content) part else copy(out), cacheable)
    }
}

// [transformPartResult] 的产物：part + 可缓存性。
class PartTransformResult(val part: ChatMessagePart, val cacheable: Boolean)
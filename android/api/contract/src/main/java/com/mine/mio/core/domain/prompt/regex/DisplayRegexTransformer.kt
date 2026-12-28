package com.mine.mio.core.domain.prompt.regex

import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexPlacement
import com.mine.mio.core.model.RegexScript

// 纯显示端正则通道：库永远存原文，渲染前经此换肤；产物不落库、不进 prompt 管线。
object DisplayRegexTransformer {

    private val engine = RegexEngine()

    // 装配面：进程级慢名单持久化注入；进程内只调一次，不调 = 名单仅进程级。
    fun installSlowScriptStore(store: SlowScriptStore) {
        SlowScriptRegistry.install(store.load()) { keys -> store.save(keys) }
    }

    // 慢名单持久化契约（feature/chat 以 SP 实现）。
    interface SlowScriptStore {
        fun load(): Set<String>
        fun save(keys: Set<String>)
    }

    // 显示语境过滤：未禁用 + 命中目标位置 + 落在显示深度闭区间（最新消息 = 0）。
    fun displayApplies(script: RegexScript, kind: RegexPlacement, depth: Int): Boolean {
        if (script.disabled) return false
        if (kind !in script.placement) return false
        val min = script.minDepth
        if (min != null && min >= 0 && depth < min) return false
        val max = script.maxDepth
        if (max != null && max >= 0 && depth > max) return false
        return true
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

    fun transformPart(
        role: ChatRole,
        part: ChatMessagePart,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)? = null,
    ): ChatMessagePart = transformPartResult(role, part, depth, scripts, macroEval).part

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

    private fun withTransformed(
        part: ChatMessagePart,
        content: String,
        kind: RegexPlacement,
        depth: Int,
        scripts: List<RegexScript>,
        macroEval: ((String) -> String)?,
        copy: (String) -> ChatMessagePart,
    ): PartTransformResult {
        val applicable = scripts.filter { displayApplies(it, kind, depth) }
        if (applicable.isEmpty()) return PartTransformResult(part, cacheable = true)
        val result = engine.run(content, applicable, macroEval = macroEval, budget = RegexRunBudget.Display)
        val out = result.text
        val cacheable = !result.applied.any { it.why == WHY_BUDGET_TOTAL }
        return PartTransformResult(if (out == content) part else copy(out), cacheable)
    }
}

class PartTransformResult(val part: ChatMessagePart, val cacheable: Boolean)

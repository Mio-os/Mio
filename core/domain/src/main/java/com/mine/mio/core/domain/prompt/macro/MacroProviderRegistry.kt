package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

// 开放宏提供者：内置业务模块（记忆/技能/工作区）与外部插件均通过本接口统一声明式注册 {{宏}}。
// 声明 macroNames 后可启用按需懒求值：仅当当前预设实际引用了其中宏名时才触发查库/计算。
interface MacroProvider {
    val id: String
    val priority: Int get() = 100
    val macroNames: Set<String> get() = emptySet()
    suspend fun resolve(context: PromptContributionContext): Map<String, String>
}

// 进程级动态宏提供者注册表：支持四级 HookScope 隔离、优先级叠加、按需懒求值与随 HarnessContext.dispose() 自动回收。
class MacroProviderRegistry {
    private val seq = AtomicLong(0L)
    private val entries = CopyOnWriteArrayList<Entry>()

    private data class Entry(
        val token: Long,
        val id: String,
        val priority: Int,
        val scope: HookScope,
        val provider: MacroProvider,
    )

    fun register(
        provider: MacroProvider,
        scope: HookScope = HookScope.Global,
    ): HarnessDisposable {
        val entry = Entry(seq.incrementAndGet(), provider.id, provider.priority, scope, provider)
        entries.removeIf { it.id == provider.id && it.scope == scope }
        entries.add(entry)
        return HarnessDisposable { entries.remove(entry) }
    }

    fun register(
        id: String,
        priority: Int = 100,
        scope: HookScope = HookScope.Global,
        macroNames: Set<String> = emptySet(),
        resolve: suspend (PromptContributionContext) -> Map<String, String>,
    ): HarnessDisposable = register(
        object : MacroProvider {
            override val id: String = id
            override val priority: Int = priority
            override val macroNames: Set<String> = macroNames
            override suspend fun resolve(context: PromptContributionContext): Map<String, String> = resolve(context)
        },
        scope = scope,
    )

    fun hasProvider(id: String): Boolean = entries.any { it.id == id }

    suspend fun resolveAll(
        context: PromptContributionContext,
        sessionId: String? = context.sessionId,
        assistantId: String? = context.assistant.id,
        runId: String? = null,
        referencedMacros: Set<String>? = null,
    ): Map<String, String> {
        if (entries.isEmpty()) return emptyMap()
        val normalizedRefs = referencedMacros?.mapTo(HashSet()) { it.trim().lowercase() }
        val matched = entries.asSequence()
            .filter { it.scope.matches(sessionId, assistantId, runId) }
            .filter { entry ->
                val declared = entry.provider.macroNames
                if (normalizedRefs == null || declared.isEmpty()) true
                else declared.any { it.trim().lowercase() in normalizedRefs }
            }
            .sortedWith(compareBy<Entry> { it.priority }.thenBy { it.token })
            .toList()
        if (matched.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (entry in matched) {
            try {
                entry.provider.resolve(context).forEach { (k, v) ->
                    val name = k.trim()
                    if (name.isNotEmpty()) out[name] = v
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                MineLog.w("MacroProviderRegistry", "macro provider ${entry.id} failed", t)
            }
        }
        return out
    }

    fun clearScope(scope: HookScope) {
        if (scope == HookScope.Global) return
        entries.removeIf { it.scope == scope }
    }
}

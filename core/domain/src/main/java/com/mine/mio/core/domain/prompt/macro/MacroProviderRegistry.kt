package com.mine.mio.core.domain.prompt.macro

import com.mine.mio.core.domain.harness.HarnessDisposable
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException

// 开放宏提供者：任意业务模块或插件均可声明式注册自定义 {{宏}}，无需修改 MacroSystem 或 ChatPromptAssembler。
interface MacroProvider {
    val id: String
    val priority: Int get() = 100
    suspend fun resolve(context: PromptContributionContext): Map<String, String>
}

// 进程级动态宏提供者注册表：支持四级 HookScope 隔离、优先级叠加与随 HarnessContext.dispose() 自动回收。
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
        resolve: suspend (PromptContributionContext) -> Map<String, String>,
    ): HarnessDisposable = register(
        object : MacroProvider {
            override val id: String = id
            override val priority: Int = priority
            override suspend fun resolve(context: PromptContributionContext): Map<String, String> = resolve(context)
        },
        scope = scope,
    )

    suspend fun resolveAll(
        context: PromptContributionContext,
        sessionId: String? = context.sessionId,
        assistantId: String? = context.assistant.id,
        runId: String? = null,
    ): Map<String, String> {
        if (entries.isEmpty()) return emptyMap()
        val matched = entries.asSequence()
            .filter { it.scope.matches(sessionId, assistantId, runId) }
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

package com.mine.mio.core.domain.harness

import com.mine.mio.core.domain.lifecycle.FlowLifecycleHook
import com.mine.mio.core.domain.lifecycle.HookRegistration
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.PersistencePartsFilter
import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.prompt.macro.MacroProvider
import com.mine.mio.core.domain.prompt.macro.MacroProviderRegistry
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.pipeline.PromptContributor
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.DynamicToolRegistry
import com.mine.mio.core.domain.tool.Tool
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// 可派生作用域容器：承载共享管道注册表、事件总线、服务表、动态工具表与开放宏表；fork 产生子作用域，dispose 级联回收全部资源。
class HarnessContext private constructor(
    val id: String,
    val scope: HookScope,
    val pipelineRegistry: TurnPipelineRegistry,
    val events: HarnessEventBus,
    val services: HarnessServiceRegistry,
    val dynamicTools: DynamicToolRegistry,
    val macroProviders: MacroProviderRegistry,
    private val parent: HarnessContext?,
) : HarnessDisposable {

    private val lock = Any()
    private val disposed = AtomicBoolean(false)
    private val children = mutableListOf<HarnessContext>()
    private val effects = mutableListOf<HarnessDisposable>()

    val isDisposed: Boolean get() = disposed.get()

    fun fork(
        scope: HookScope = this.scope,
        id: String = "${this.id}/${childSeq.incrementAndGet()}",
    ): HarnessContext {
        val child = HarnessContext(
            id = id,
            scope = scope,
            pipelineRegistry = pipelineRegistry,
            events = events,
            services = services,
            dynamicTools = dynamicTools,
            macroProviders = macroProviders,
            parent = this,
        )
        val alreadyDisposed = synchronized(lock) {
            if (disposed.get()) true else {
                children += child
                false
            }
        }
        if (alreadyDisposed) child.dispose()
        return child
    }

    fun effect(disposeAction: () -> Unit): HarnessDisposable =
        effect(HarnessDisposable(disposeAction))

    fun effect(disposable: HarnessDisposable): HarnessDisposable {
        val wrapped = object : HarnessDisposable {
            private val once = AtomicBoolean(false)
            override fun dispose() {
                if (!once.compareAndSet(false, true)) return
                synchronized(lock) { effects.remove(this) }
                runCatching { disposable.dispose() }
                    .onFailure { MineLog.w("HarnessContext", "dispose effect failed in $id", it) }
            }
        }
        val alreadyDisposed = synchronized(lock) {
            if (disposed.get()) true else {
                effects += wrapped
                false
            }
        }
        if (alreadyDisposed) {
            wrapped.dispose()
            return HarnessDisposable.NOOP
        }
        return wrapped
    }

    // ---- 服务注册 ----

    fun <T : Any> provide(key: ServiceKey<T>, service: T): HarnessDisposable =
        effect(services.provide(key, service))

    fun <T : Any> serviceOrNull(key: ServiceKey<T>): T? = services.getOrNull(key)

    fun <T : Any> requireService(key: ServiceKey<T>): T = services.require(key)

    // ---- 事件与洋葱中间件 ----

    fun <P> on(
        key: HarnessEventKey<P, Unit>,
        priority: Int = 100,
        handler: suspend (P) -> Unit,
    ): HarnessDisposable = effect(events.on(key, priority, scope, handler))

    fun onRaw(
        eventName: String,
        priority: Int = 100,
        handler: suspend (Any?) -> Unit,
    ): HarnessDisposable = effect(events.onRaw(eventName, priority, scope, handler))

    fun <P, R> waterfall(
        key: HarnessEventKey<P, R>,
        priority: Int = 100,
        middleware: suspend (input: P, next: suspend (P) -> R) -> R,
    ): HarnessDisposable = effect(events.waterfall(key, priority, scope, middleware))

    // ---- 既有管道注册表桥接（自动继承 scope 并随 dispose 反注册） ----

    fun registerTurnHook(hook: TurnLifecycleHook): HarnessDisposable =
        bind(pipelineRegistry.registerTurnHook(hook, scope))

    fun registerFlowHook(hook: FlowLifecycleHook): HarnessDisposable =
        bind(pipelineRegistry.registerFlowHook(hook, scope))

    fun registerStepHook(id: String, hook: AgentHook, priority: Int = 100): HarnessDisposable =
        bind(pipelineRegistry.registerStepHook(id, hook, priority, scope))

    fun registerSessionHook(hook: SessionLifecycleHook): HarnessDisposable =
        bind(pipelineRegistry.registerSessionHook(hook, scope))

    fun registerPersistencePartsFilter(
        id: String,
        filter: PersistencePartsFilter,
        priority: Int = 100,
    ): HarnessDisposable = bind(pipelineRegistry.registerPersistencePartsFilter(id, filter, priority, scope))

    fun registerPromptContributor(contributor: PromptContributor): HarnessDisposable =
        bind(pipelineRegistry.registerPromptContributor(contributor, scope))

    // ---- 动态工具与开放宏注册（随作用域 dispose 自动反注册） ----

    fun registerTool(tool: Tool): HarnessDisposable =
        effect(dynamicTools.register(tool))

    fun registerToolProvider(id: String, provider: () -> List<Tool>): HarnessDisposable =
        effect(dynamicTools.registerProvider(id, provider))

    fun registerMacroProvider(provider: MacroProvider): HarnessDisposable =
        effect(macroProviders.register(provider, scope))

    fun registerMacroProvider(
        id: String,
        priority: Int = 100,
        resolve: suspend (PromptContributionContext) -> Map<String, String>,
    ): HarnessDisposable = effect(macroProviders.register(id, priority, scope, resolve))

    private fun bind(registration: HookRegistration): HarnessDisposable =
        effect { registration.unregister() }

    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        parent?.detachChild(this)
        val childSnapshot: List<HarnessContext>
        val effectSnapshot: List<HarnessDisposable>
        synchronized(lock) {
            childSnapshot = children.toList().asReversed()
            children.clear()
            effectSnapshot = effects.toList().asReversed()
            effects.clear()
        }
        childSnapshot.forEach { it.dispose() }
        effectSnapshot.forEach { it.dispose() }
    }

    private fun detachChild(child: HarnessContext) {
        synchronized(lock) { children.remove(child) }
    }

    companion object {
        private val childSeq = AtomicLong(0L)

        fun root(
            id: String = "root",
            pipelineRegistry: TurnPipelineRegistry = TurnPipelineRegistry(),
            events: HarnessEventBus = HarnessEventBus(),
            services: HarnessServiceRegistry = HarnessServiceRegistry(),
            dynamicTools: DynamicToolRegistry = DynamicToolRegistry(),
            macroProviders: MacroProviderRegistry = MacroProviderRegistry(),
        ): HarnessContext = HarnessContext(
            id = id,
            scope = HookScope.Global,
            pipelineRegistry = pipelineRegistry,
            events = events,
            services = services,
            dynamicTools = dynamicTools,
            macroProviders = macroProviders,
            parent = null,
        )
    }
}

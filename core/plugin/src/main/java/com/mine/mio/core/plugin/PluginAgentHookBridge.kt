package com.mine.mio.core.plugin

import com.mine.mio.core.domain.lifecycle.HookErrorPolicy
import com.mine.mio.core.domain.lifecycle.HookExecutionMode
import com.mine.mio.core.domain.lifecycle.HookRegistration
import com.mine.mio.core.domain.lifecycle.HookScope
import com.mine.mio.core.domain.lifecycle.SessionLifecycleHook
import com.mine.mio.core.domain.lifecycle.SessionLifecycleInput
import com.mine.mio.core.domain.lifecycle.SessionLifecycleSource
import com.mine.mio.core.domain.lifecycle.SubagentEndContext
import com.mine.mio.core.domain.lifecycle.SubagentLifecycleHook
import com.mine.mio.core.domain.lifecycle.SubagentStartContext
import com.mine.mio.core.domain.lifecycle.SubagentStartDecision
import com.mine.mio.core.domain.lifecycle.TurnActivity
import com.mine.mio.core.domain.lifecycle.TurnAfterContext
import com.mine.mio.core.domain.lifecycle.TurnAfterResult
import com.mine.mio.core.domain.lifecycle.TurnBeforeContext
import com.mine.mio.core.domain.lifecycle.TurnBeforeResult
import com.mine.mio.core.domain.lifecycle.TurnCommittedContext
import com.mine.mio.core.domain.lifecycle.TurnErrorContext
import com.mine.mio.core.domain.lifecycle.TurnLifecycleHook
import com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry
import com.mine.mio.core.domain.lifecycle.TurnSettledContext
import com.mine.mio.core.domain.lifecycle.TurnStoppingInput
import com.mine.mio.core.domain.lifecycle.TurnStoppingResult
import com.mine.mio.core.domain.prompt.macro.MacroProvider
import com.mine.mio.core.domain.prompt.macro.MacroProviderRegistry
import com.mine.mio.core.domain.prompt.pipeline.PromptContributionContext
import com.mine.mio.core.domain.prompt.pipeline.PromptContributor
import com.mine.mio.core.domain.prompt.pipeline.PromptSection
import com.mine.mio.core.domain.tool.AgentHook
import com.mine.mio.core.domain.tool.CompactBeforeDecision
import com.mine.mio.core.domain.tool.CompactErrorContext
import com.mine.mio.core.domain.tool.PermissionHookDecision
import com.mine.mio.core.domain.tool.PermissionRequestContext
import com.mine.mio.core.domain.tool.PluginCustomEventPayload
import com.mine.mio.core.domain.tool.PluginPermission
import com.mine.mio.core.domain.tool.PostStepDecision
import com.mine.mio.core.domain.tool.PreStepDecision
import com.mine.mio.core.domain.tool.RequestAfterContext
import com.mine.mio.core.domain.tool.RequestDecision
import com.mine.mio.core.domain.tool.RequestErrorContext
import com.mine.mio.core.domain.tool.RequestErrorDecision
import com.mine.mio.core.domain.tool.ToolCallContext
import com.mine.mio.core.domain.tool.ToolGateDecision
import com.mine.mio.core.model.PromptMessage
import com.mine.mio.core.model.ToolResultContent
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// JS 插件 → Agent 运行时热插拔桥：
// 监听 PluginManager 已装插件与配置变化，自动将启用且持有 "agent.hooks" 权限的插件钩子挂载到 TurnPipelineRegistry，
// 停用、升级、改配置或卸载时自动注销旧句柄；所有 JS 回调在隔离 V8/Node 沙箱内执行并受该插件权限白名单约束。
class PluginAgentHookBridge(
    private val pluginManager: PluginManager,
    private val registry: TurnPipelineRegistry,
    scope: CoroutineScope,
    private val engine: PluginJsEngine? = null,
    private val harnessEvents: com.mine.mio.core.domain.harness.HarnessEventBus? = null,
    private val macroProviders: MacroProviderRegistry? = null,
) : AutoCloseable {

    private val lock = Any()
    private val activeRegistrations = mutableListOf<HookRegistration>()
    private val observerJob: Job

    init {
        syncNow()
        observerJob = scope.launch {
            combine(pluginManager.plugins, pluginManager.configVersion) { _, _ -> Unit }
                .collect { syncNow() }
        }
    }

    fun syncNow(plugins: List<InstalledPlugin>? = null) {
        synchronized(lock) {
            val current = plugins ?: pluginManager.plugins.value
            val previous = activeRegistrations.toList()
            val next = mutableListOf<HookRegistration>()
            // 先注册新句柄（按 id+scope 原地替换），再注销旧句柄，彻底消灭热重载瞬间的空注册表竞态窗口。
            current
                .filter { it.enabled && it.manifest.hooks.isNotEmpty() && PluginPermission.AGENT_HOOKS.key in it.manifest.permissions }
                .forEach { plugin ->
                    plugin.manifest.hooks.forEachIndexed { index, spec ->
                        registerOne(plugin, spec, index)?.let { next += it }
                    }
                }
            previous.forEach { it.unregister() }
            activeRegistrations.clear()
            activeRegistrations.addAll(next)
        }
    }

    override fun close() {
        observerJob.cancel()
        synchronized(lock) {
            activeRegistrations.forEach { it.unregister() }
            activeRegistrations.clear()
        }
    }

    private fun registerOne(plugin: InstalledPlugin, spec: PluginHookSpec, index: Int): HookRegistration? {
        val hookId = "plugin:${plugin.manifest.id}:${spec.event}:${spec.handler}#$index"
        val hookScope = resolveScope(plugin, spec)
        return when (spec.event) {
            in PluginHookEvents.TURN_EVENTS -> registry.registerTurnHook(buildTurnHook(hookId, plugin, spec), hookScope)
            in PluginHookEvents.STEP_TOOL_EVENTS -> registry.registerStepHook(hookId, buildStepHook(plugin, spec), spec.priority, hookScope)
            in PluginHookEvents.SUBAGENT_EVENTS -> registry.registerSubagentHook(buildSubagentHook(hookId, plugin, spec), hookScope)
            in PluginHookEvents.SESSION_EVENTS -> registry.registerSessionHook(buildSessionHook(hookId, plugin, spec), hookScope)
            in PluginHookEvents.PROMPT_EVENTS -> registry.registerPromptContributor(buildPromptContributor(hookId, plugin, spec), hookScope)
            in PluginHookEvents.MACRO_EVENTS -> registerMacroHook(hookId, plugin, spec, hookScope)
            else -> if (PluginHookEvents.isCustomEvent(spec.event)) {
                registerCustomEventHook(plugin, spec, hookScope)
            } else null
        }
    }

    private fun registerCustomEventHook(
        plugin: InstalledPlugin,
        spec: PluginHookSpec,
        hookScope: HookScope,
    ): HookRegistration? {
        val bus = harnessEvents ?: return null
        val disposable = bus.onRaw(spec.event, spec.priority, hookScope) { rawPayload ->
            val payloadJson = when (rawPayload) {
                is PluginCustomEventPayload -> kotlinx.serialization.json.buildJsonObject {
                    put("event", kotlinx.serialization.json.JsonPrimitive(spec.event))
                    put("sourcePluginId", kotlinx.serialization.json.JsonPrimitive(rawPayload.sourcePluginId))
                    val parsed = runCatching {
                        kotlinx.serialization.json.Json.parseToJsonElement(rawPayload.rawJson)
                    }.getOrElse { kotlinx.serialization.json.JsonPrimitive(rawPayload.rawJson) }
                    put("payload", parsed)
                }.toString()
                null -> kotlinx.serialization.json.buildJsonObject {
                    put("event", kotlinx.serialization.json.JsonPrimitive(spec.event))
                    put("payload", kotlinx.serialization.json.JsonNull)
                }.toString()
                else -> kotlinx.serialization.json.buildJsonObject {
                    put("event", kotlinx.serialization.json.JsonPrimitive(spec.event))
                    put("payload", kotlinx.serialization.json.JsonPrimitive(rawPayload.toString()))
                }.toString()
            }
            runHookSafe(plugin, spec, payloadJson, Unit) {}
        }
        return HookRegistration { disposable.dispose() }
    }

    private fun resolveScope(plugin: InstalledPlugin, spec: PluginHookSpec): HookScope {
        if (spec.attachment == "opt_in") {
            return HookScope.OptIn(
                key = "${plugin.manifest.id}:${spec.handler}",
                pluginId = plugin.manifest.id,
            )
        }
        return when (spec.scope) {
            "assistant" -> spec.scopeId?.takeIf { it.isNotBlank() }?.let { HookScope.Assistant(it) } ?: HookScope.Global
            "session" -> spec.scopeId?.takeIf { it.isNotBlank() }?.let { HookScope.Session(it) } ?: HookScope.Global
            else -> HookScope.Global
        }
    }

    private fun buildTurnHook(hookId: String, plugin: InstalledPlugin, spec: PluginHookSpec): TurnLifecycleHook =
        object : TurnLifecycleHook {
            override val id: String = hookId
            override val priority: Int = spec.priority
            override val committedExecutionMode: HookExecutionMode = HookExecutionMode.BACKGROUND

            override suspend fun beforeTurn(context: TurnBeforeContext): TurnBeforeResult {
                if (spec.event != PluginHookEvents.TURN_BEFORE) return TurnBeforeResult.PASS
                val reporter = activityReporter(hookId, "turn/before", context.turn.reportActivity)
                spec.label.takeIf { it.isNotBlank() }?.let(reporter)
                return runHookSafe(plugin, spec, PluginHookCoders.encodeTurnBefore(context), TurnBeforeResult.PASS, reporter) {
                    PluginHookCoders.decodeTurnBefore(it)
                }
            }

            override suspend fun onTurnStopping(context: TurnStoppingInput): TurnStoppingResult {
                if (spec.event != PluginHookEvents.TURN_STOPPING) return TurnStoppingResult.AllowStop
                val reporter = activityReporter(hookId, "turn/stopping", context.turn.reportActivity)
                spec.label.takeIf { it.isNotBlank() }?.let(reporter)
                return runHookSafe(plugin, spec, PluginHookCoders.encodeTurnStopping(context), TurnStoppingResult.AllowStop, reporter) {
                    PluginHookCoders.decodeTurnStopping(it)
                }
            }

            override suspend fun afterTurn(context: TurnAfterContext): TurnAfterResult {
                if (spec.event != PluginHookEvents.TURN_AFTER) return TurnAfterResult.Keep
                val reporter = activityReporter(hookId, "turn/after", context.turn.reportActivity)
                spec.label.takeIf { it.isNotBlank() }?.let(reporter)
                return runHookSafe(plugin, spec, PluginHookCoders.encodeTurnAfter(context), TurnAfterResult.Keep, reporter) {
                    PluginHookCoders.decodeTurnAfter(it)
                }
            }

            override suspend fun onTurnCommittedAsync(context: TurnCommittedContext) {
                if (spec.event != PluginHookEvents.TURN_COMMITTED) return
                runHookSafe(plugin, spec, PluginHookCoders.encodeTurnCommitted(context), Unit) { Unit }
            }

            override suspend fun onTurnError(context: TurnErrorContext) {
                if (spec.event != PluginHookEvents.TURN_ERROR) return
                runHookSafe(plugin, spec, PluginHookExtraCoders.encodeTurnError(context), Unit) { Unit }
            }

            override suspend fun onTurnSettled(context: TurnSettledContext) {
                if (spec.event != PluginHookEvents.TURN_SETTLED) return
                runHookSafe(plugin, spec, PluginHookExtraCoders.encodeTurnSettled(context), Unit) { Unit }
            }
        }

    private fun activityReporter(
        hookId: String,
        stage: String,
        sink: (TurnActivity?) -> Unit,
    ): (String) -> Unit = { label ->
        val clean = label.trim()
        if (clean.isEmpty()) sink(null) else sink(TurnActivity(hookId, stage, clean.take(120)))
    }

    private fun buildStepHook(plugin: InstalledPlugin, spec: PluginHookSpec): AgentHook =
        object : AgentHook {
            override val toolMatcher: String? = spec.matcher
            override val onError: HookErrorPolicy =
                if (spec.onError == "deny") HookErrorPolicy.DENY else HookErrorPolicy.ALLOW

            override suspend fun onPreStep(step: Int, messages: List<PromptMessage>): PreStepDecision {
                if (spec.event != PluginHookEvents.STEP_BEFORE) return PreStepDecision.Allow
                return runHookSafe(plugin, spec, PluginHookCoders.encodePreStep(step, messages), PreStepDecision.Allow) {
                    PluginHookCoders.decodePreStep(it, messages)
                }
            }

            override suspend fun onPostStep(step: Int, messages: List<PromptMessage>): PostStepDecision {
                if (spec.event != PluginHookEvents.STEP_AFTER) return PostStepDecision.Keep
                return runHookSafe(plugin, spec, PluginHookCoders.encodePreStep(step, messages), PostStepDecision.Keep) {
                    PluginHookExtraCoders.decodePostStep(it, messages)
                }
            }

            override suspend fun onRequest(step: Int, model: String?): RequestDecision {
                if (spec.event != PluginHookEvents.REQUEST_BEFORE) return RequestDecision.Allow
                return runHookSafe(plugin, spec, PluginHookCoders.encodeRequest(step, model), RequestDecision.Allow) {
                    PluginHookCoders.decodeRequest(it)
                }
            }

            override suspend fun onRequestError(context: RequestErrorContext): RequestErrorDecision {
                if (spec.event != PluginHookEvents.REQUEST_ERROR) return RequestErrorDecision.Propagate
                val payload = PluginHookCoders.encodeRequestError(context)
                return runHookSafe(plugin, spec, payload, RequestErrorDecision.Propagate) {
                    PluginHookCoders.decodeRequestError(it, context.messages)
                }
            }

            override suspend fun onToolPreExecute(call: ToolCallContext): ToolGateDecision? {
                if (spec.event != PluginHookEvents.TOOL_BEFORE) return null
                // onError == "deny" 时透传异常，由 AgentHookBus 执行 fail-closed 拦截。
                return if (onError == HookErrorPolicy.DENY) {
                    PluginHookCoders.decodeToolPre(invokeJsHook(plugin, spec, PluginHookCoders.encodeToolPre(call)))
                } else {
                    runHookSafe(plugin, spec, PluginHookCoders.encodeToolPre(call), null) {
                        PluginHookCoders.decodeToolPre(it)
                    }
                }
            }

            override suspend fun onToolPostExecute(call: ToolCallContext, result: ToolResultContent): ToolResultContent? {
                if (spec.event != PluginHookEvents.TOOL_AFTER) return null
                return runHookSafe(plugin, spec, PluginHookCoders.encodeToolPost(call, result), null) {
                    PluginHookCoders.decodeToolPost(it, result)
                }
            }

            override suspend fun onToolPostFailure(call: ToolCallContext, result: ToolResultContent): List<String> {
                if (spec.event != PluginHookEvents.TOOL_ERROR) return emptyList()
                return runHookSafe(plugin, spec, PluginHookCoders.encodeToolPost(call, result), emptyList()) {
                    PluginHookCoders.decodeStringList(it, "additionalContexts")
                }
            }

            override suspend fun onToolAdditionalContext(call: ToolCallContext, result: ToolResultContent): List<String> {
                if (spec.event != PluginHookEvents.TOOL_ADDITIONAL_CONTEXT) return emptyList()
                return runHookSafe(plugin, spec, PluginHookCoders.encodeToolPost(call, result), emptyList()) {
                    PluginHookCoders.decodeStringList(it, "additionalContexts")
                }
            }

            override suspend fun onPermissionRequest(context: PermissionRequestContext): PermissionHookDecision {
                if (spec.event != PluginHookEvents.PERMISSION_REQUEST) return PermissionHookDecision.Pass
                val payload = PluginHookExtraCoders.encodePermissionRequest(context)
                return if (onError == HookErrorPolicy.DENY) {
                    PluginHookExtraCoders.decodePermissionRequest(invokeJsHook(plugin, spec, payload))
                } else {
                    runHookSafe(plugin, spec, payload, PermissionHookDecision.Pass) {
                        PluginHookExtraCoders.decodePermissionRequest(it)
                    }
                }
            }

            override suspend fun onBeforeCompact(step: Int, messageCount: Int): CompactBeforeDecision {
                if (spec.event != PluginHookEvents.COMPACT_BEFORE) return CompactBeforeDecision.Allow
                return runHookSafe(plugin, spec, PluginHookCoders.encodeBeforeCompact(step, messageCount), CompactBeforeDecision.Allow) {
                    PluginHookCoders.decodeBeforeCompact(it)
                }
            }

            override suspend fun onRequestAfter(context: RequestAfterContext) {
                if (spec.event != PluginHookEvents.REQUEST_AFTER) return
                runHookSafe(plugin, spec, PluginHookExtraCoders.encodeRequestAfter(context), Unit) { Unit }
            }

            override suspend fun onCompactError(context: CompactErrorContext) {
                if (spec.event != PluginHookEvents.COMPACT_ERROR) return
                runHookSafe(plugin, spec, PluginHookExtraCoders.encodeCompactError(context), Unit) { Unit }
            }
        }

    private fun buildSubagentHook(hookId: String, plugin: InstalledPlugin, spec: PluginHookSpec): SubagentLifecycleHook =
        object : SubagentLifecycleHook {
            override val id: String = hookId
            override val priority: Int = spec.priority

            override suspend fun onSubagentStart(context: SubagentStartContext): SubagentStartDecision {
                if (spec.event != PluginHookEvents.SUBAGENT_START) return SubagentStartDecision.Allow
                return runHookSafe(plugin, spec, PluginHookExtraCoders.encodeSubagentStart(context), SubagentStartDecision.Allow) {
                    PluginHookExtraCoders.decodeSubagentStart(it)
                }
            }

            override suspend fun onSubagentEnd(context: SubagentEndContext) {
                if (spec.event != PluginHookEvents.SUBAGENT_END) return
                runHookSafe(plugin, spec, PluginHookExtraCoders.encodeSubagentEnd(context), Unit) { Unit }
            }
        }

    private fun buildSessionHook(hookId: String, plugin: InstalledPlugin, spec: PluginHookSpec): SessionLifecycleHook =
        object : SessionLifecycleHook {
            override val id: String = hookId
            override val priority: Int = spec.priority

            override fun appliesTo(input: SessionLifecycleInput): Boolean = when (spec.event) {
                PluginHookEvents.SESSION_EVENT -> true
                PluginHookEvents.SESSION_STARTUP -> input.source == SessionLifecycleSource.STARTUP
                PluginHookEvents.SESSION_RESUME -> input.source == SessionLifecycleSource.RESUME
                PluginHookEvents.SESSION_COMPACT -> input.source == SessionLifecycleSource.COMPACT
                PluginHookEvents.SESSION_DELETED -> input.source == SessionLifecycleSource.DELETE
                else -> false
            }

            override suspend fun onSessionEvent(input: SessionLifecycleInput): List<String> =
                runHookSafe(plugin, spec, PluginHookCoders.encodeSessionEvent(input), emptyList()) {
                    PluginHookCoders.decodeStringList(it, "contexts")
                }
        }

    private fun registerMacroHook(
        hookId: String,
        plugin: InstalledPlugin,
        spec: PluginHookSpec,
        hookScope: HookScope,
    ): HookRegistration? {
        val macros = macroProviders ?: return null
        val declared = spec.matcher?.split(',', '|', ' ')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.toSet()
            .orEmpty()
        val disposable = macros.register(
            object : MacroProvider {
                override val id: String = hookId
                override val priority: Int = spec.priority
                override val macroNames: Set<String> = declared
                override suspend fun resolve(context: PromptContributionContext): Map<String, String> =
                    runHookSafe(plugin, spec, PluginHookExtraCoders.encodePromptContribute(context), emptyMap()) {
                        PluginHookExtraCoders.decodePromptMacros(it)
                    }
            },
            scope = hookScope,
        )
        return HookRegistration { disposable.dispose() }
    }

    private fun buildPromptContributor(hookId: String, plugin: InstalledPlugin, spec: PluginHookSpec): PromptContributor =
        object : PromptContributor {
            override val id: String = hookId
            override val priority: Int = spec.priority

            override suspend fun contribute(context: PromptContributionContext): List<PromptSection> {
                if (spec.event != PluginHookEvents.PROMPT_CONTRIBUTE) return emptyList()
                return runHookSafe(plugin, spec, PluginHookExtraCoders.encodePromptContribute(context), emptyList()) {
                    PluginHookExtraCoders.decodePromptContribute(it, hookId)
                }
            }

            override suspend fun transformMessages(
                context: PromptContributionContext,
                messages: List<PromptMessage>,
            ): List<PromptMessage> {
                if (spec.event != PluginHookEvents.PROMPT_TRANSFORM) return messages
                return runHookSafe(plugin, spec, PluginHookExtraCoders.encodePromptTransform(context, messages), messages) {
                    PluginHookExtraCoders.decodePromptTransform(it, messages)
                }
            }

            override suspend fun prefixRevision(
                sessionId: String?,
                assistant: com.mine.mio.core.model.Assistant,
                config: com.mine.mio.core.model.SessionConfig,
                modelWireId: String,
            ): Any? {
                if (spec.event != PluginHookEvents.PROMPT_PREFIX_REVISION) return null
                return runHookSafe(
                    plugin,
                    spec,
                    PluginHookExtraCoders.encodePromptPrefixRevision(sessionId, assistant, config, modelWireId),
                    null,
                ) {
                    PluginHookExtraCoders.decodePromptPrefixRevision(it)
                }
            }
        }

    private suspend fun <T> runHookSafe(
        plugin: InstalledPlugin,
        spec: PluginHookSpec,
        payloadJson: String,
        fallback: T,
        activityReporter: ((String) -> Unit)? = null,
        decode: (String?) -> T,
    ): T = try {
        decode(invokeJsHook(plugin, spec, payloadJson, activityReporter))
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        MineLog.w("PluginHook", "插件钩子失败 ${plugin.manifest.id}/${spec.event}:${spec.handler}", t as? Exception)
        fallback
    }

    private suspend fun invokeJsHook(
        plugin: InstalledPlugin,
        spec: PluginHookSpec,
        payloadJson: String,
        activityReporter: ((String) -> Unit)? = null,
    ): String? {
        val activeEngine = engine ?: pluginManager.requireJsEngine()
        val baseBridges = pluginManager.bridgesFor(plugin.manifest)
        // 保持 bridgesFingerprint 恒定：TURN_REPORT_ACTIVITY_BRIDGE 始终在 agent.hooks 权限下注册，
        // 每次回合钩子调用时仅就地替换为当前协程的实时活动上报桥，100% 并发安全且不破池化缓存。
        val bridges = if (activityReporter != null && PluginHostBridges.TURN_REPORT_ACTIVITY_BRIDGE in baseBridges) {
            baseBridges + (PluginHostBridges.TURN_REPORT_ACTIVITY_BRIDGE to PluginBridge { args ->
                activityReporter(args.getOrNull(0).orEmpty())
                "ok"
            })
        } else {
            baseBridges
        }
        val payloadLiteral = PluginJsEngine.jsStringLiteral(payloadJson)
        val hasOrchestrationPerm = PluginPermission.LLM_COMPLETE.key in plugin.manifest.permissions ||
            PluginPermission.AGENT_RUN_TASK.key in plugin.manifest.permissions
        val defaultTimeout = when {
            hasOrchestrationPerm -> PluginJsEngine.ORCHESTRATION_HOOK_TIMEOUT_MS
            spec.event == PluginHookEvents.TURN_COMMITTED -> PluginJsEngine.HOOK_TIMEOUT_MS
            else -> DEFAULT_SYNC_HOOK_TIMEOUT_MS
        }
        val timeoutMs = spec.timeoutMs ?: defaultTimeout
        val fn = spec.handler
        val sandboxKey = PluginSandboxKey(
            pluginId = plugin.manifest.id,
            scriptFingerprint = plugin.script.hashCode().toString() + ":" + plugin.script.length,
            bridgesFingerprint = bridges.keys.sorted().joinToString(","),
        )
        return activeEngine.executePooled(
            key = sandboxKey,
            script = plugin.script,
            scriptName = "${plugin.manifest.id}/hook/$fn.js",
            bridges = bridges,
            preamble = PluginBridges.MIO_BRIDGE_PREAMBLE,
            entryExpression = "Promise.resolve($fn(JSON.parse($payloadLiteral))).then(function(__r){ return (__r === undefined || __r === null) ? null : JSON.stringify(__r); })",
            timeoutMs = timeoutMs,
        )
    }

    companion object {
        private const val DEFAULT_SYNC_HOOK_TIMEOUT_MS = 15_000L
    }
}

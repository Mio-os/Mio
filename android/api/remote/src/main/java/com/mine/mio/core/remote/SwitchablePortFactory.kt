@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.mine.mio.core.remote

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

/**
 * 零孤立协程域的动态热切 StateFlow：
 * - `.value` 实时同步读当前节点，零异步追赶竞态、零启动期提前触发 `localBackendLazy`；
 * - `.collect` 随 `router.activeClient` 自动取消旧节点并重订新节点。
 */
private class SwitchableStateFlow<T>(
    private val router: BackendRouter,
    private val select: (MioClient) -> StateFlow<T>,
) : StateFlow<T> {
    override val value: T get() = select(router.current).value
    override val replayCache: List<T> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        router.activeClient
            .flatMapLatest { select(it) }
            .distinctUntilChanged()
            .collect(collector)
        awaitCancellation()
    }
}

private class SwitchableSharedFlow<T>(
    private val router: BackendRouter,
    private val select: (MioClient) -> SharedFlow<T>,
) : SharedFlow<T> {
    override val replayCache: List<T> get() = select(router.current).replayCache

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        router.activeClient
            .flatMapLatest { select(it) }
            .collect(collector)
        awaitCancellation()
    }
}

/**
 * R8 安全动态分流代理工厂：取代 68 个手写 `Switchable*` 样板类。
 * - 不匹配任何硬编码方法名（仅按返回类型 `StateFlow` / `SharedFlow` / `Flow` 分派）；
 * - `equals`/`hashCode`/`toString` 就地处理，绝不触发 `localBackendLazy`；
 * - `InvocationTargetException` 显式解包还原真实业务异常。
 */
internal inline fun <reified T : Any> BackendRouter.switchablePort(
    hotSwitchFlows: Boolean = true,
    noinline select: (MioClient) -> T,
): T = createSwitchablePort(this, T::class.java, hotSwitchFlows, select)

@Suppress("UNCHECKED_CAST")
internal fun <T : Any> createSwitchablePort(
    router: BackendRouter,
    iface: Class<T>,
    hotSwitchFlows: Boolean,
    select: (MioClient) -> T,
): T {
    val zeroArgStreamCache = ConcurrentHashMap<Method, Any>()
    return Proxy.newProxyInstance(
        iface.classLoader,
        arrayOf(iface),
    ) { proxy, method, rawArgs ->
        if (method.declaringClass == Any::class.java) {
            return@newProxyInstance when (method.name) {
                "toString" -> "SwitchablePort(${iface.simpleName})"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === rawArgs?.firstOrNull()
                else -> invokeTarget(proxy, method, rawArgs)
            }
        }
        val args = rawArgs?.takeIf { it.isNotEmpty() }
        val returnType = method.returnType
        when {
            returnType == StateFlow::class.java -> {
                if (args == null) {
                    zeroArgStreamCache.computeIfAbsent(method) {
                        SwitchableStateFlow(router) { client ->
                            invokeTarget(select(client), method, null) as StateFlow<Any?>
                        }
                    }
                } else {
                    val captured = args.clone()
                    SwitchableStateFlow(router) { client ->
                        invokeTarget(select(client), method, captured) as StateFlow<Any?>
                    }
                }
            }

            returnType == SharedFlow::class.java -> {
                if (args == null) {
                    zeroArgStreamCache.computeIfAbsent(method) {
                        SwitchableSharedFlow(router) { client ->
                            invokeTarget(select(client), method, null) as SharedFlow<Any?>
                        }
                    }
                } else {
                    val captured = args.clone()
                    SwitchableSharedFlow(router) { client ->
                        invokeTarget(select(client), method, captured) as SharedFlow<Any?>
                    }
                }
            }

            hotSwitchFlows && returnType == Flow::class.java -> {
                if (args == null) {
                    zeroArgStreamCache.computeIfAbsent(method) {
                        router.activeClient.flatMapLatest { client ->
                            invokeTarget(select(client), method, null) as Flow<Any?>
                        }
                    }
                } else {
                    val captured = args.clone()
                    router.activeClient.flatMapLatest { client ->
                        invokeTarget(select(client), method, captured) as Flow<Any?>
                    }
                }
            }

            else -> invokeTarget(select(router.current), method, args)
        }
    } as T
}

private fun invokeTarget(target: Any, method: Method, args: Array<out Any?>?): Any? = try {
    if (args == null) method.invoke(target) else method.invoke(target, *args)
} catch (e: InvocationTargetException) {
    throw e.targetException ?: e
}

/**
 * 挂在 `BackendRouter.socket` 上的唯一可热切总插座：
 * 消费面（Desktop / CLI / 测试 / Koin 投影）全部通过此单一实例访问当前激活节点。
 */
internal class SwitchableMioClient(
    private val router: BackendRouter,
) : MioClient {
    override val nodeId: String get() = router.current.nodeId
    override val isRemote: Boolean get() = router.current.isRemote

    override val chat: MioChatPorts = MioChatPorts(
        providers = router.switchablePort { it.chat.providers },
        models = router.switchablePort { it.chat.models },
        assistants = router.switchablePort { it.chat.assistants },
        sessions = router.switchablePort { it.chat.sessions },
        messages = router.switchablePort { it.chat.messages },
        config = router.switchablePort { it.chat.config },
        selection = router.switchablePort { it.chat.selection },
        sessionFork = router.switchablePort { it.chat.sessionFork },
        sessionSend = router.switchablePort { it.chat.sessionSend },
        sessionLifecycle = router.switchablePort { it.chat.sessionLifecycle },
    )

    override val agent: MioAgentPorts = MioAgentPorts(
        commands = router.switchablePort { it.agent.commands },
        queries = router.switchablePort { it.agent.queries },
        interactions = SwitchableAgentInteractions(router),
        presentation = router.switchablePort { it.agent.presentation },
        timelineUpdates = router.switchablePort { it.agent.timelineUpdates },
        permissions = router.switchablePort { it.agent.permissions },
        todos = router.switchablePort { it.agent.todos },
        sessionLogs = router.switchablePort { it.agent.sessionLogs },
        backgroundJobs = router.switchablePort { it.agent.backgroundJobs },
    )

    override val assets: MioAssetPorts = MioAssetPorts(
        containers = router.switchablePort { it.assets.containers },
        workspaces = router.switchablePort { it.assets.workspaces },
        containerFiles = router.switchablePort { it.assets.containerFiles },
        hostFs = router.switchablePort { it.assets.hostFs },
        containerRuntime = router.switchablePort { it.assets.containerRuntime },
        knowledgeBases = router.switchablePort { it.assets.knowledgeBases },
        knowledgeIndex = router.switchablePort { it.assets.knowledgeIndex },
        memory = router.switchablePort { it.assets.memory },
        presets = router.switchablePort { it.assets.presets },
        regexes = router.switchablePort { it.assets.regexes },
        regexGroups = router.switchablePort { it.assets.regexGroups },
        skills = router.switchablePort { it.assets.skills },
        attachments = router.switchablePort { it.assets.attachments },
        nodeFiles = router.switchablePort { it.assets.nodeFiles },
    )

    override val automation: MioAutomationPorts = MioAutomationPorts(
        automations = router.switchablePort { it.automation.automations },
        manualAutomation = router.switchablePort { it.automation.manualAutomation },
        resultNotices = router.switchablePort { it.automation.resultNotices },
    )

    override val tools: MioToolPorts = MioToolPorts(
        mcpServers = router.switchablePort { it.tools.mcpServers },
        toolSettings = router.switchablePort { it.tools.toolSettings },
        toolDescriptions = router.switchablePort { it.tools.toolDescriptions },
        webSearchSettings = router.switchablePort { it.tools.webSearchSettings },
        webSearch = router.switchablePort { it.tools.webSearch },
        toolCatalog = router.switchablePort { it.tools.toolCatalog },
        mcpToolRegistry = router.switchablePort { it.tools.mcpToolRegistry },
        mcpOAuth = router.switchablePort { it.tools.mcpOAuth },
        permissionEnvironments = router.switchablePort { it.tools.permissionEnvironments },
        workspaceSources = router.switchablePort { it.tools.workspaceSources },
        plugins = router.switchablePort { it.tools.plugins },
        pluginRuntimeStatus = router.switchablePort { it.tools.pluginRuntimeStatus },
    )

    override val media: MioMediaPorts = MioMediaPorts(
        library = router.switchablePort { it.media.library },
        voiceProfiles = router.switchablePort { it.media.voiceProfiles },
        asr = router.switchablePort { it.media.asr },
        tts = router.switchablePort(hotSwitchFlows = false) { it.media.tts },
        geminiVoices = router.switchablePort { it.media.geminiVoices },
        advancedImageProfiles = router.switchablePort { it.media.advancedImageProfiles },
        videoProfiles = router.switchablePort { it.media.videoProfiles },
        imageGeneration = router.switchablePort { it.media.imageGeneration },
        advancedImageGeneration = router.switchablePort { it.media.advancedImageGeneration },
        comfyDefinitions = router.switchablePort { it.media.comfyDefinitions },
        comfyProfileTest = router.switchablePort { it.media.comfyProfileTest },
        comfyImageJobs = router.switchablePort { it.media.comfyImageJobs },
        videoGeneration = router.switchablePort { it.media.videoGeneration },
    )

    override val system: MioSystemPorts = MioSystemPorts(
        userProfile = router.switchablePort { it.system.userProfile },
        nodeBackground = router.switchablePort { it.system.nodeBackground },
        nodeAuth = router.switchablePort { it.system.nodeAuth },
        usageStats = router.switchablePort { it.system.usageStats },
        storageStats = router.switchablePort { it.system.storageStats },
        remoteModels = router.switchablePort { it.system.remoteModels },
        chatStream = router.switchablePort(hotSwitchFlows = false) { it.system.chatStream },
        dataBackup = router.switchablePort { it.system.dataBackup },
        storageCleaner = router.switchablePort { it.system.storageCleaner },
        networkLogs = router.switchablePort { it.system.networkLogs },
        flowTelemetry = router.switchablePort { it.system.flowTelemetry },
    )
}

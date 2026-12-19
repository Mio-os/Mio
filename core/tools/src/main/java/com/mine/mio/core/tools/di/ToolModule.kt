package com.mine.mio.core.tools.di

import com.mine.mio.core.domain.tool.AgentHookBus
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.SessionPermissions
import com.mine.mio.core.domain.tool.ToolDispatcher
import com.mine.mio.core.tools.SessionPermissionController
import com.mine.mio.core.tools.ToolDispatcherImpl
import com.mine.mio.core.tools.ToolPolicyRegistry
import com.mine.mio.core.tools.local.MediaJobProvider
import com.mine.mio.core.tools.mcp.McpBackgroundTaskManager
import com.mine.mio.core.tools.mcp.McpOAuthCoordinatorImpl
import com.mine.mio.core.tools.mcp.McpToolRegistryImpl
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.module
import java.io.File

// 工具引擎纯 JVM 装配：MCP OAuth 协调器 + MCP 注册表（连接/发现/后台任务）+ 媒体后台作业提供者 + 分发。
// ToolCatalog 装配在宿主（Android 侧在 app/di/AppModules.kt，服务端在 :server）。
// localQualifier 非空时（Android 传入 named("local_backend")），工具引擎固定绑定本机仓库，杜绝切远端节点后串台。
fun toolCoreModule(
    localQualifier: Qualifier? = null,
    cacheDir: Scope.() -> File,
): Module = module {
    // get() = core:network 注册的共享 OkHttpClient（按类型取，无模块依赖）。
    single<McpOAuthCoordinator>(named("local_backend")) {
        val servers = getOrNull<com.mine.mio.core.domain.repository.McpServerRepository>(localQualifier)
        McpOAuthCoordinatorImpl(
            http = get(),
            settings = get(localQualifier),
            serverUrlForId = { serverId -> servers?.getById(serverId)?.url?.trim()?.takeIf { it.isNotEmpty() } },
        )
    }
    single<McpOAuthCoordinator> { get<McpOAuthCoordinator>(named("local_backend")) }
    single { McpBackgroundTaskManager(sink = getOrNull()) }
    single { MediaJobProvider(videos = get(localQualifier), comfyImages = get(localQualifier), sink = getOrNull()) }
    single<McpToolRegistry>(named("local_backend")) {
        McpToolRegistryImpl(
            base = get(),
            settings = get(localQualifier),
            oauth = get(localQualifier),
            imageOutDir = File(cacheDir(), "mcp-images"),
            backgroundTasks = get(),
            media = getOrNull(localQualifier),
        )
    }
    single<McpToolRegistry> { get<McpToolRegistry>(named("local_backend")) }
    // SessionPermissionController owns tool admission and approval.
    single { AgentHookBus.EMPTY }
    single { ToolPolicyRegistry.withBuiltins() }
    single {
        val baseHooks = get<AgentHookBus>()
        val dynamicHooks = getOrNull<com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry>()?.stepHookBus
        val effectiveHooks = if (dynamicHooks == null) baseHooks else AgentHookBus.composite(baseHooks, dynamicHooks)
        SessionPermissionController(
            get(),
            get(localQualifier),
            get(localQualifier),
            questions = get(),
            hooks = effectiveHooks,
            policyRegistry = get(),
            flowHub = getOrNull() ?: com.mine.mio.core.domain.observability.FlowTelemetryHub.shared,
        )
    }
    single<com.mine.mio.core.domain.tool.ToolOfferPolicy> { get<SessionPermissionController>() }
    single<SessionPermissions>(named("local_backend")) { get<SessionPermissionController>() }
    single<SessionPermissions> { get<SessionPermissionController>() }
    // 会话激活集：search_tools 命中件与超长工具落盘自动揭示的 read_tool_output 记入，下一轮并进 tools 声明。
    single { com.mine.mio.core.domain.tool.ToolRevealRegistry() }
    single { com.mine.mio.core.tools.ToolOutputSpillStore(File(cacheDir(), "tool-spill")) }
    // 工具分发总线：同时挂接 TurnPipelineRegistry.stepHookBus（按 sessionId/assistantId/runId 解析四级作用域）。
    single<ToolDispatcher> {
        val baseHooks = get<AgentHookBus>()
        val registry = getOrNull<com.mine.mio.core.domain.lifecycle.TurnPipelineRegistry>()
        val dynamicHooks = registry?.stepHookBus
        val effectiveHooks = if (dynamicHooks == null) baseHooks else AgentHookBus.composite(baseHooks, dynamicHooks)
        ToolDispatcherImpl(
            catalog = get(localQualifier),
            hooks = effectiveHooks,
            permissions = get(),
            spillStore = get(),
            revealRegistry = get(),
            includeDefaultSpillHook = registry?.hasStepHook(com.mine.mio.core.tools.ToolOutputSpillHook.HOOK_ID) != true,
            harnessEvents = getOrNull(),
            flowHub = getOrNull() ?: com.mine.mio.core.domain.observability.FlowTelemetryHub.shared,
        )
    }
}

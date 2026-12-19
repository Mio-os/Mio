package com.mine.mio.core.server

import com.mine.mio.core.server.api.ApiError
import com.mine.mio.core.server.api.ApiErrorCodes
import com.mine.mio.core.server.api.HealthResponse
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.routes.installAssetRoutes
import com.mine.mio.core.server.routes.installAssistantAssetRoutes
import com.mine.mio.core.server.routes.installCoreRoutes
import com.mine.mio.core.server.routes.installFileRoutes
import com.mine.mio.core.server.routes.installKnowledgeAndMemoryRoutes
import com.mine.mio.core.server.routes.installMediaRoutes
import com.mine.mio.core.server.routes.installFlowRoutes
import com.mine.mio.core.server.routes.installOpsAndPluginRoutes
import com.mine.mio.core.server.routes.installPlatformRoutes
import com.mine.mio.core.server.routes.installRuntimeRoutes
import com.mine.mio.core.server.routes.installRuntimeSyncRoutes
import com.mine.mio.core.server.routes.installVoiceAndCreationRoutes
import com.mine.mio.core.server.routes.installWorkEnvRoutes
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.CallFailed
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.sse.SSE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

fun Application.installMioServer(
    config: ServerConfig,
    services: MioServerServices,
    eventBus: ServerEventBus = ServerEventBus(),
    contributors: List<ServerRouteContributor> = emptyList(),
) {
    config.validate()
    val auth = ServerAuth(config.token)
    val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val sessionBridge = SessionLiveBridge(services, eventBus, bridgeScope)
    services.agentPresentation?.let { eventBus.bridgePresentation(it, bridgeScope) }
    services.runtimeTimelineUpdates?.let { eventBus.bridgeTimeline(it, bridgeScope) }
    services.comfyImageJobs?.let { jobs ->
        bridgeScope.launch { jobs.jobs.drop(1).collect { eventBus.invalidate(InvalidateScopes.IMAGE_GEN) } }
    }
    services.videoGeneration?.let { videos ->
        bridgeScope.launch { videos.tasks.drop(1).collect { eventBus.invalidate(InvalidateScopes.VIDEO_GEN) } }
    }
    services.automations?.let { automations ->
        bridgeScope.launch {
            automations.tasks.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.AUTOMATIONS)
            }
        }
        bridgeScope.launch {
            automations.runChanges.collect { eventBus.invalidate(InvalidateScopes.AUTOMATIONS) }
        }
    }
    services.automationDeliveries?.let { deliveries ->
        bridgeScope.launch {
            deliveries.updatedSessions.collect { sessionId ->
                eventBus.invalidate(InvalidateScopes.AUTOMATION_DELIVERIES, sessionId)
                eventBus.invalidate(InvalidateScopes.MESSAGES, sessionId)
                eventBus.invalidate(InvalidateScopes.AUTOMATIONS)
            }
        }
    }
    services.pluginRuntimeStatus?.let { statusProvider ->
        bridgeScope.launch {
            statusProvider.statuses.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.PLUGINS)
            }
        }
    }
    services.backgroundJobs?.let { center ->
        bridgeScope.launch {
            center.jobs.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.BACKGROUND_JOBS)
            }
        }
    }
    services.agentPresentation?.let { presentation ->
        bridgeScope.launch {
            presentation.activeAutomationRuns.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.ACTIVE_AUTOMATIONS)
            }
        }
    }
    services.userProfile?.let { profileRepo ->
        bridgeScope.launch {
            profileRepo.userProfile.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.USER_PROFILE)
            }
        }
    }
    services.mcpToolRegistry?.let { reg ->
        bridgeScope.launch {
            reg.connectionStates.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME)
            }
        }
        bridgeScope.launch {
            reg.serverStatuses.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME)
            }
        }
    }
    services.mcpOAuth?.let { oauth ->
        bridgeScope.launch {
            oauth.authorizedServerIds.drop(1).distinctUntilChanged().collect {
                eventBus.invalidate(InvalidateScopes.MCP_RUNTIME)
            }
        }
    }
    monitor.subscribe(ApplicationStopped) {
        sessionBridge.close()
        eventBus.close()
        bridgeScope.cancel()
    }

    install(ContentNegotiation) {
        json(ServerProtocol.json)
    }
    install(readableBadRequestPlugin)
    install(SSE)

    routing {
        route(ServerProtocol.API_PREFIX) {
            install(bearerAuthPlugin(auth))
            get("/health") {
                call.respond(HealthResponse())
            }
            get("/info") {
                call.respond(
                    ServerInfoResponse(
                        nodeId = config.nodeId,
                        name = config.nodeName,
                        osName = config.osName.ifBlank { System.getProperty("os.name").orEmpty() },
                        arch = System.getProperty("os.arch").orEmpty(),
                        protocolVersion = ServerProtocol.VERSION,
                        capabilities = config.capabilities,
                        platform = config.platform.wire,
                        runtimeMode = config.runtimeMode.wire,
                    ),
                )
            }
            installCoreRoutes(services, eventBus, sessionBridge)
            installAssistantAssetRoutes(services)
            installRuntimeRoutes(services, eventBus, sessionBridge)
            installRuntimeSyncRoutes(services, eventBus)
            installWorkEnvRoutes(services, eventBus)
            installKnowledgeAndMemoryRoutes(services, eventBus)
            installAssetRoutes(services, eventBus)
            installMediaRoutes(services, auth, eventBus)
            installFileRoutes(services)
            installPlatformRoutes(
                services,
                eventBus,
                linuxEnvEnabled = ServerCapabilities.WORKENV_PROOT in config.capabilities,
            )
            installOpsAndPluginRoutes(services, eventBus)
            installFlowRoutes(services)
            installVoiceAndCreationRoutes(services, eventBus)
            contributors.forEach { contributor ->
                with(contributor) { install() }
            }
        }
    }
}

class MioHttpServer(
    val config: ServerConfig,
    private val services: MioServerServices,
    val eventBus: ServerEventBus = ServerEventBus(),
    private val contributors: List<ServerRouteContributor> = emptyList(),
) : AutoCloseable {
    private var server: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    fun start(wait: Boolean = false): MioHttpServer {
        config.validate()
        val embedded = embeddedServer(CIO, host = config.host, port = config.port) {
            installMioServer(config, services, eventBus, contributors)
        }
        server = embedded
        embedded.start(wait = wait)
        return this
    }

    suspend fun actualPort(): Int {
        val connectors = server?.engine?.resolvedConnectors().orEmpty()
        return connectors.firstOrNull()?.port ?: config.port
    }

    fun stop(gracePeriodMillis: Long = 500L, timeoutMillis: Long = 2_000L) {
        server?.stop(gracePeriodMillis, timeoutMillis)
        server = null
    }

    override fun close() = stop()
}

// 统一拦截 JSON 反序列化/请求体缺失导致的 400 异常，避免 Ktor 默认返回空体 400 让调用方盲猜字段名。
private val readableBadRequestPlugin = createApplicationPlugin("MioReadableBadRequest") {
    on(CallFailed) { call, cause ->
        if (call.response.isCommitted) return@on
        val badRequest = cause as? BadRequestException
            ?: cause as? ContentTransformationException
            ?: return@on
        call.respond(
            HttpStatusCode.BadRequest,
            ApiError(code = ApiErrorCodes.BAD_REQUEST, message = formatBadRequestMessage(badRequest)),
        )
    }
}

internal fun formatBadRequestMessage(error: Throwable): String {
    var deepest: Throwable = error
    var depth = 0
    while (deepest.cause != null && deepest.cause !== deepest && depth < 8) {
        deepest = deepest.cause!!
        depth++
    }
    val raw = deepest.message?.trim().takeIf { !it.isNullOrBlank() }
        ?: error.message?.trim().takeIf { !it.isNullOrBlank() }
        ?: "Invalid request payload"
    val cleaned = raw
        .replace(Regex("com\\.mine\\.mio\\.[a-zA-Z0-9_.]+\\."), "")
        .lineSequence()
        .firstOrNull()
        .orEmpty()
        .take(260)
    return if (cleaned.isNotBlank()) "Invalid request body: $cleaned" else "Invalid request body"
}

package com.mine.mio.core.server

import com.mine.mio.core.server.api.HealthResponse
import com.mine.mio.core.server.api.InvalidateScopes
import com.mine.mio.core.server.api.ServerInfoResponse
import com.mine.mio.core.server.api.ServerProtocol
import com.mine.mio.core.server.routes.installAssetRoutes
import com.mine.mio.core.server.routes.installCoreRoutes
import com.mine.mio.core.server.routes.installKnowledgeAndMemoryRoutes
import com.mine.mio.core.server.routes.installMediaRoutes
import com.mine.mio.core.server.routes.installOpsAndPluginRoutes
import com.mine.mio.core.server.routes.installPlatformRoutes
import com.mine.mio.core.server.routes.installRuntimeRoutes
import com.mine.mio.core.server.routes.installVoiceAndCreationRoutes
import com.mine.mio.core.server.routes.installWorkEnvRoutes
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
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
    monitor.subscribe(ApplicationStopped) {
        sessionBridge.close()
        eventBus.close()
        bridgeScope.cancel()
    }

    install(ContentNegotiation) {
        json(ServerProtocol.json)
    }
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
                        osName = System.getProperty("os.name").orEmpty(),
                        arch = System.getProperty("os.arch").orEmpty(),
                        protocolVersion = ServerProtocol.VERSION,
                        capabilities = config.capabilities,
                    ),
                )
            }
            installCoreRoutes(services, eventBus, sessionBridge)
            installRuntimeRoutes(services, eventBus, sessionBridge)
            installWorkEnvRoutes(services, eventBus)
            installKnowledgeAndMemoryRoutes(services, eventBus)
            installAssetRoutes(services, eventBus)
            installMediaRoutes(services, auth, eventBus)
            installPlatformRoutes(services, eventBus)
            installOpsAndPluginRoutes(services, eventBus)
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

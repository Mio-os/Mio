package com.mine.mio.server

import com.mine.mio.core.assembly.DesktopNodeConfig
import com.mine.mio.core.assembly.MioCoreScopes
import com.mine.mio.core.assembly.defaultServerCapabilitiesFor
import com.mine.mio.core.assembly.mioDesktopNodeModules
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.browser.cdp.CdpBrowserProcessManager
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.model.log.MineLog
import com.mine.mio.core.runtime.HeadlessBootstrap
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import com.mine.mio.core.server.MioHttpServer
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerConfig
import com.mine.mio.core.server.ServerRouteContributor
import com.mine.mio.core.server.api.ServerCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.koin.core.Koin
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication

class HeadlessMioServer private constructor(
    val identity: ResolvedServerIdentity,
    val httpServer: MioHttpServer,
    private val koinApp: KoinApplication,
    private val dataStoreScope: CoroutineScope,
) : AutoCloseable {

    val koin: Koin get() = koinApp.koin

    suspend fun actualPort(): Int = httpServer.actualPort()

    override fun close() {
        runCatching { httpServer.stop() }
        runCatching { koin.get<TimeTriggerEngine>().stop() }
        runCatching { koin.getOrNull<com.mine.mio.core.domain.harness.HarnessContext>()?.dispose() }
        runCatching { (koin.getOrNull<com.mine.mio.core.plugin.PluginJsEngine>() as? AutoCloseable)?.close() }
        runCatching { koin.get<CdpBrowserProcessManager>().close() }
        runCatching { koin.get<MioCoreScopes>().shutdown() }
        closeDatabases(koin)
        runCatching { runBlocking { dataStoreScope.coroutineContext.job.cancelAndJoin() } }
        runCatching { koinApp.close() }
    }

    companion object {
        val DEFAULT_CAPABILITIES: Set<String> = setOf(
            ServerCapabilities.CORE_CHAT,
            ServerCapabilities.WORKENV,
            ServerCapabilities.KNOWLEDGE,
            ServerCapabilities.MEMORY,
            ServerCapabilities.SKILLS,
            ServerCapabilities.PLUGINS,
            ServerCapabilities.AUTOMATION,
            ServerCapabilities.MEDIA,
            ServerCapabilities.STATS,
            ServerCapabilities.WEB_SEARCH,
            ServerCapabilities.VOICE,
            ServerCapabilities.CREATION,
            ServerCapabilities.OBSERVABILITY_FLOW,
        )

        suspend fun start(
            options: ServerLaunchOptions,
            contributors: List<ServerRouteContributor> = emptyList(),
        ): HeadlessMioServer {
            installConsoleLogging()
            val identity = ServerCli.resolveIdentity(options)
            val serverConfig = ServerConfig(
                host = options.host,
                port = options.port,
                token = identity.state.token,
                nodeId = identity.state.nodeId,
                nodeName = identity.state.name,
                platform = options.platform,
                capabilities = defaultServerCapabilitiesFor(options.platform),
            )
            serverConfig.validate()

            val nodeConfig = DesktopNodeConfig(
                platform = options.platform,
                dataDir = options.dataDir,
                nodeName = identity.state.name,
                directAccess = options.directAccess,
                workspaceDir = options.workspaceDir,
                nodeBinary = options.nodeBinary,
                browserBinary = options.browserBinary,
                autoProvisionRuntime = options.autoProvisionRuntime,
            )
            val backupPaths = nodeConfig.ensureDirectories()
            // 开库前先完成任何待收敛的覆盖恢复对账（与 Android 启动对账口径一致）
            runCatching { RestoreReconciler(backupPaths).reconcile() }
            val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

            val app = koinApplication {
                modules(mioDesktopNodeModules(nodeConfig, backupPaths, dataStoreScope))
            }

            try {
                app.koin.get<HeadlessBootstrap>().run(waitForSeeding = true)
                val http = MioHttpServer(
                    config = serverConfig,
                    services = app.koin.get<MioServerServices>(),
                    contributors = contributors,
                ).start(wait = false)
                return HeadlessMioServer(identity, http, app, dataStoreScope)
            } catch (t: Throwable) {
                runCatching { app.koin.get<MioCoreScopes>().shutdown() }
                closeDatabases(app.koin)
                runCatching { dataStoreScope.coroutineContext.job.cancelAndJoin() }
                runCatching { app.close() }
                throw t
            }
        }

        // 服务端 MineLog 汇点：把插件/内核/工作区/浏览器的告警与错误直写 stderr，供 systemd/journalctl 完整采集。
        fun installConsoleLogging() {
            MineLog.install { level, tag, message, error ->
                val ts = Instant.now().toString()
                val lvl = if (level == MineLog.Level.E) "ERROR" else "WARN"
                val line = buildString {
                    append(ts).append(" [").append(lvl).append("] [").append(tag).append("] ").append(message)
                    if (error != null) {
                        val sw = StringWriter()
                        error.printStackTrace(PrintWriter(sw))
                        append('\n').append(sw.toString().trimEnd())
                    }
                }
                System.err.println(line)
            }
        }

        private fun closeDatabases(koin: Koin) {
            runCatching { koin.get<MioDatabase>().close() }
            runCatching { koin.get<UsageDatabase>().close() }
            runCatching { koin.get<RuntimeLogDatabase>().close() }
            runCatching { koin.get<MemoryDatabase>().close() }
            runCatching { koin.get<KnowledgeDatabase>().close() }
        }
    }
}

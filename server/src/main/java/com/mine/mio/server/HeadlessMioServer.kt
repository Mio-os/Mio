package com.mine.mio.server

import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.backup.BackupHostInfo
import com.mine.mio.core.backup.BackupPaths
import com.mine.mio.core.backup.RestoreReconciler
import com.mine.mio.core.backup.di.dataBackupCoreModule
import com.mine.mio.core.database.db.FlowExecutionDatabase
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.VideoDatabase
import com.mine.mio.core.database.di.databaseJvmModule
import com.mine.mio.core.datastore.di.dataStoreCoreModule
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.di.knowledgeJvmModule
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.di.memoryJvmModule
import com.mine.mio.core.network.di.networkCoreModule
import com.mine.mio.core.repository.di.RepositoryPaths
import com.mine.mio.core.repository.di.repositoryCoreModule
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.server.MioHttpServer
import com.mine.mio.core.server.MioServerServices
import com.mine.mio.core.server.ServerConfig
import com.mine.mio.core.server.ServerRouteContributor
import com.mine.mio.core.server.api.ServerCapabilities
import com.mine.mio.core.tools.di.toolCoreModule
import com.mine.mio.core.workenv.di.hostWorkEnvModule
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
        runCatching {
            val scopes = koin.get<ServerRuntimeScopes>()
            scopes.runtimeScope.cancel()
            scopes.ioScope.cancel()
        }
        runCatching { koin.get<MioDatabase>().close() }
        runCatching { koin.get<VideoDatabase>().close() }
        runCatching { koin.get<FlowExecutionDatabase>().close() }
        runCatching { koin.get<MemoryDatabase>().close() }
        runCatching { koin.get<KnowledgeDatabase>().close() }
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
            ServerCapabilities.FLOWS,
            ServerCapabilities.MEDIA,
            ServerCapabilities.STATS,
        )

        suspend fun start(
            options: ServerLaunchOptions,
            contributors: List<ServerRouteContributor> = emptyList(),
        ): HeadlessMioServer {
            val identity = ServerCli.resolveIdentity(options)
            val serverConfig = ServerConfig(
                host = options.host,
                port = options.port,
                token = identity.state.token,
                nodeId = identity.state.nodeId,
                nodeName = identity.state.name,
                capabilities = DEFAULT_CAPABILITIES,
            )
            serverConfig.validate()

            val dbDir = File(options.dataDir, "databases").apply { mkdirs() }
            val dsDir = File(options.dataDir, "datastore").apply { mkdirs() }
            val filesDir = File(options.dataDir, "files").apply { mkdirs() }
            val cacheDir = File(options.dataDir, "cache").apply { mkdirs() }
            val noBackupDir = File(options.dataDir, "no-backup").apply { mkdirs() }
            val backupPaths = BackupPaths(
                filesDir = filesDir,
                databasesDir = dbDir,
                sharedPrefsDir = File(filesDir, "prefs"),
                datastoreDir = dsDir,
            )
            // 开库前先完成任何待收敛的覆盖恢复对账（与 Android 启动对账口径一致）
            runCatching { RestoreReconciler(backupPaths).reconcile() }
            val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

            val app = koinApplication {
                modules(
                    databaseJvmModule(dbDir),
                    dataStoreCoreModule({ dsDir }, scope = { dataStoreScope }),
                    networkCoreModule { cacheDir },
                    memoryJvmModule(dbDir),
                    knowledgeJvmModule(dbDir, cacheDir),
                    repositoryCoreModule(paths = { RepositoryPaths(filesDir, cacheDir, noBackupDir) }),
                    dataBackupCoreModule(
                        paths = { backupPaths },
                        hostInfo = { BackupHostInfo(appVersionName = "mio-server", device = identity.state.name) },
                    ),
                    toolCoreModule { cacheDir },
                    hostWorkEnvModule(
                        baseDir = File(filesDir, "workenv"),
                        skillsDir = File(filesDir, "skills"),
                        defaultDirectAccess = options.directAccess,
                    ),
                    automationModule,
                    headlessRuntimeModule(filesDir, cacheDir),
                    headlessToolCatalogModule(filesDir, cacheDir),
                )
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
                runCatching { app.koin.get<MioDatabase>().close() }
                runCatching { app.koin.get<VideoDatabase>().close() }
                runCatching { app.koin.get<FlowExecutionDatabase>().close() }
                runCatching { app.koin.get<MemoryDatabase>().close() }
                runCatching { app.koin.get<KnowledgeDatabase>().close() }
                runCatching { dataStoreScope.coroutineContext.job.cancelAndJoin() }
                runCatching { app.close() }
                throw t
            }
        }
    }
}

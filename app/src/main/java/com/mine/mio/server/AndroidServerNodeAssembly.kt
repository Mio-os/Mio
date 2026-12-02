package com.mine.mio.server

import android.content.Context
import com.mine.mio.core.assembly.MioCoreScopes
import com.mine.mio.core.assembly.activateHeadlessRuntime
import com.mine.mio.core.assembly.sharedAgentRuntimeModule
import com.mine.mio.core.assembly.sharedCoreServicesAndToolsModule
import com.mine.mio.core.assembly.sharedPluginAndSkillModule
import com.mine.mio.core.assembly.sharedServerServicesModule
import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.browserTools
import com.mine.mio.core.database.db.MioDatabase
import com.mine.mio.core.database.db.RuntimeLogDatabase
import com.mine.mio.core.database.db.UsageDatabase
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.tool.DaemonState
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.knowledge.db.KnowledgeDatabase
import com.mine.mio.core.knowledge.di.knowledgeModule
import com.mine.mio.core.memory.db.MemoryDatabase
import com.mine.mio.core.memory.di.memoryModule
import com.mine.mio.core.mobile.di.mobileModule
import com.mine.mio.core.mobile.tool.mobileTools
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.plugin.AndroidJsSandboxEngine
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.core.repository.di.repositoryModule
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.tools.android.toolAndroidModule
import com.mine.mio.core.tools.local.google.googleTools
import com.mine.mio.core.tools.local.webgrab.webGrabTools
import com.mine.mio.core.workenv.android.workenvAndroidModule
import com.mine.mio.di.AndroidPluginHostPlatformBridge
import com.mine.mio.di.dataBackupAndroidModule
import com.mine.mio.infra.SystemPermissionGatewayImpl
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.koin.android.ext.koin.androidContext
import org.koin.core.Koin
import org.koin.core.KoinApplication
import org.koin.dsl.koinApplication
import org.koin.dsl.module

internal fun startAndroidServerKoin(appContext: Context): KoinApplication = koinApplication {
    androidContext(appContext)
    modules(
        repositoryModule,
        toolAndroidModule,
        knowledgeModule,
        workenvAndroidModule,
        memoryModule,
        mobileModule,
        dataBackupAndroidModule,
        automationModule(managedScope = { get<MioCoreScopes>().runtimeScope }),
        sharedAgentRuntimeModule { androidContext().filesDir },
        sharedPluginAndSkillModule(
            filesDir = { androidContext().filesDir },
            platformBridge = { AndroidPluginHostPlatformBridge(get(), get()) },
        ),
        sharedCoreServicesAndToolsModule(
            filesDir = { androidContext().filesDir },
            cacheDir = { androidContext().cacheDir },
            platformTools = { fDir, uploadDir, cDir ->
                googleTools(
                    context = androidContext(),
                    bases = listOf(fDir, uploadDir),
                    media = get(),
                    messages = get(),
                ) +
                    webGrabTools(androidContext()) +
                    browserTools(get(), androidContext()) +
                    mobileTools(get(), get(), get(), File(cDir, "mobile_screenshot"), getOrNull())
            },
        ),
        androidServerPlatformModule(),
        sharedServerServicesModule { File(androidContext().filesDir, "avatars") },
    )
}

internal fun closeAndroidServerDatabases(koin: Koin) {
    runCatching { koin.get<MioDatabase>().close() }
    runCatching { koin.get<UsageDatabase>().close() }
    runCatching { koin.get<RuntimeLogDatabase>().close() }
    runCatching { koin.get<MemoryDatabase>().close() }
    runCatching { koin.get<KnowledgeDatabase>().close() }
}

private fun androidServerPlatformModule() = module {
    single<HostPlatform> { HostPlatform.ANDROID }
    single { BrowserSession() }
    single<PluginJsEngine> { AndroidJsSandboxEngine(androidContext()) }
    single<KeepAliveControl> { ServerProcessKeepAliveControl }
    single<SystemPermissionGateway> { SystemPermissionGatewayImpl(androidContext(), get()) }
    single {
        val koin = getKoin()
        HeadlessBootstrap(
            providerRepo = get(),
            assistantRepo = get(),
            presetRepo = get(),
            sessionRepo = get(),
            selection = get(),
            selectionStore = get(),
            memoryExtraction = get(),
            automationRepo = get(),
            runtime = get(),
            subagentSupervisor = get(),
            onRuntimeReady = { activateHeadlessRuntime(koin) },
        )
    }
}

private object ServerProcessKeepAliveControl : KeepAliveControl {
    override val daemonState: StateFlow<DaemonState> = MutableStateFlow(DaemonState(running = true))
    override fun isBatteryOptimizationIgnored() = true
    override fun requestIgnoreBatteryOptimization() {}
    override fun isNotificationAllowed() = true
    override fun openNotificationSettings() {}
    override fun openAutoStartSettings() {}
    override fun syncDaemonState() {}
}

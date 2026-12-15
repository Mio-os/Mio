package com.mine.mio.di

import com.mine.mio.core.assembly.LOCAL_BACKEND_QUALIFIER
import com.mine.mio.core.assembly.MioCoreScopes
import com.mine.mio.core.assembly.sharedCoreServicesAndToolsModule
import com.mine.mio.core.automation.di.automationModule
import com.mine.mio.core.browser.AndroidBrowserBackend
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.browser.browserTools
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.knowledge.di.knowledgeModule
import com.mine.mio.core.memory.di.memoryModule
import com.mine.mio.core.mobile.AndroidDeviceBackend
import com.mine.mio.core.mobile.di.mobileModule
import com.mine.mio.core.mobile.tool.mobileTools
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import com.mine.mio.core.tools.android.toolAndroidModule
import com.mine.mio.core.tools.local.google.googleTools
import com.mine.mio.core.tools.local.webgrab.webGrabTools
import com.mine.mio.core.workenv.android.workenvAndroidModule
import com.mine.mio.feature.assistant.di.assistantModule
import com.mine.mio.feature.automation.di.automationFeatureModule
import com.mine.mio.feature.chat.di.chatModule
import com.mine.mio.feature.creation.CreationLibraryViewModel
import com.mine.mio.feature.creation.VideoCreationModel
import com.mine.mio.feature.datadetails.di.dataDetailsModule
import com.mine.mio.feature.datamanage.di.dataManageModule
import com.mine.mio.feature.globalconfig.di.globalConfigModule
import com.mine.mio.feature.home.di.homeModule
import com.mine.mio.feature.imagegen.AdvancedImageProfilesViewModel
import com.mine.mio.feature.knowledge.di.knowledgeFeatureModule
import com.mine.mio.feature.logcat.di.logcatModule
import com.mine.mio.feature.memory.di.memoryFeatureModule
import com.mine.mio.feature.netcapture.di.netcaptureModule
import com.mine.mio.feature.pets.di.petsModule
import com.mine.mio.feature.preset.di.presetModule
import com.mine.mio.feature.provider.di.providerModule
import com.mine.mio.feature.regex.di.regexModule
import com.mine.mio.feature.settings.di.settingsModule
import com.mine.mio.feature.skill.di.skillFeatureModule
import com.mine.mio.feature.tools.di.toolsModule
import com.mine.mio.feature.userprofile.di.userProfileModule
import com.mine.mio.feature.videogen.VideoProfilesViewModel
import com.mine.mio.feature.voice.di.voiceModule
import com.mine.mio.feature.workenv.di.workenvFeatureModule
import com.mine.mio.infra.BootstrapService
import com.mine.mio.notify.AgentLiveUpdateCoordinator
import com.mine.mio.notify.AgentLiveUpdateRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    val localBackend = LOCAL_BACKEND_QUALIFIER
    single<HostPlatform> { HostPlatform.ANDROID }
    viewModel {
        val api = get<MioApi>()
        CreationLibraryViewModel(
            models = api.chat.models,
            profiles = api.media.advancedImageProfiles,
            simple = get(),
            advanced = get(),
            media = api.media.library,
            saved = get(),
            imageJobs = api.media.comfyImageJobs,
        )
    }
    viewModel {
        AdvancedImageProfilesViewModel(
            repository = get<MioApi>().media.advancedImageProfiles,
            service = get(),
        )
    }
    viewModel {
        val api = get<MioApi>()
        VideoCreationModel(
            service = api.media.videoGeneration,
            profiles = api.media.videoProfiles,
            saved = get(),
        )
    }
    viewModel { VideoProfilesViewModel(repository = get<MioApi>().media.videoProfiles) }
    // Android WebView 浏览器会话（工具面经 platformTools 接入）
    single { BrowserSession() }
    // Android 原生内嵌 Rust 内核运行时与 5 大平台插头回调桥
    single { RustEmbeddedRuntime() }
    single {
        val ctx = androidContext()
        val koin = getKoin()
        AndroidRustHostBridge(
            browserProvider = { AndroidBrowserBackend(koin.get(), ctx) },
            deviceProvider = {
                AndroidDeviceBackend(
                    bridge = koin.get(),
                    capture = koin.get(),
                    adb = koin.get(),
                    shotDir = File(ctx.cacheDir, "mobile_screenshot"),
                    privilegedShell = koin.getOrNull(),
                    virtualDisplay = koin.getOrNull(),
                )
            },
            sandboxProvider = { koin.getOrNull<PluginJsEngine>() },
            workenvCapsProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.workenvCapabilities(
                    engine = koin.get(),
                    filesDir = ctx.filesDir,
                )
            },
            prootLaunchSpecProvider = { req ->
                com.mine.mio.server.AndroidProotSandboxResolver.resolveProotLaunchSpec(
                    engine = koin.get(),
                    req = req,
                )
            },
            privilegedExecProvider = { req ->
                com.mine.mio.server.AndroidProotSandboxResolver.executePrivilegedShell(
                    engine = koin.get(),
                    req = req,
                )
            },
            defaultShellTrackProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.defaultShellTrack(koin.get())
            },
            linuxEnvProvider = { koin.get<com.mine.mio.core.workenv.WorkEnvEngine>().linuxEnv },
            rootfsDirProvider = { envId ->
                com.mine.mio.server.AndroidProotSandboxResolver.resolveContainerRootfsDir(
                    engine = koin.get(),
                    envId = envId,
                )
            },
            hostFsProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.createHostFsDelegate(
                    engine = koin.get(),
                )
            },
            workenvCapabilityDetailProvider = { koin.get<com.mine.mio.core.workenv.WorkEnvEngine>().probe.get() },
            mediaCodecProvider = { com.mine.mio.core.tools.android.AndroidMediaCodec },
            webGrabPageFetcher = { url, format ->
                com.mine.mio.core.tools.android.AndroidToolsBridge.fetchPage(ctx, url, format)
            },
            googleLensUploader = { bytes ->
                com.mine.mio.core.tools.android.AndroidToolsBridge.uploadGoogleLens(ctx, bytes)
            },
            wakeupScheduler = { nextFireAtMs ->
                com.mine.mio.infra.AutomationWakeupScheduler.schedule(ctx, nextFireAtMs)
            },
        )
    }
    // 后台流体云（Android 16 原生 Live Updates + 就地工具审批，聊天与桌宠统一覆盖）
    single {
        val api = get<MioApi>()
        val notifyScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var coordinatorRef: AgentLiveUpdateCoordinator? = null
        val renderer = AgentLiveUpdateRenderer(
            app = androidContext() as android.app.Application,
            scope = notifyScope,
            onAvatarLoaded = { coordinatorRef?.onAvatarLoaded() },
        )
        get<com.mine.mio.core.domain.remote.NodeCacheRegistry>().registerOnSwitch { _, _ ->
            renderer.clearAvatarCache()
        }
        AgentLiveUpdateCoordinator(
            presentation = api.agent.presentation,
            interactions = api.agent.interactions,
            commands = api.agent.commands,
            sessions = api.chat.sessions,
            assistants = api.chat.assistants,
            settings = get(),
            isForeground = get<com.mine.mio.feature.chat.notify.AppForegroundTracker>().isForeground,
            sink = renderer,
            scope = notifyScope,
        ).also { coordinatorRef = it }
    }
    // 启动引导：首次播种内置服务商/助手/默认预设/系统任务 + 恢复上次选中 + Rounds 冷启补评（幂等）；
    // 全部仓储固定绑定本机后端，避免切远端节点时把本地种子或清理打到远端。
    single {
        val koin = getKoin()
        BootstrapService(
            providerRepo = get(localBackend),
            assistantRepo = get(localBackend),
            presetRepo = get(localBackend),
            sessionRepo = get(localBackend),
            settingsRepo = get(localBackend),
            selection = get(),
            selectionStore = get(localBackend),
            memoryExtraction = get(),
            automationRepo = get(localBackend),
            automationOrchestrator = get(),
            timeTriggerEngine = get(),
            runtime = get(),
            subagentSupervisor = get(),
            startBackgroundDelivery = {
                koin.get<com.mine.mio.core.runtime.RuntimeBackgroundDelivery>()
                koin.get<com.mine.mio.core.runtime.SubagentSupervisor>()
                    .start(koin.get<MioCoreScopes>().runtimeScope)
            },
        )
    }
    // 各 feature 的 ViewModel 装配 + 跨平台统一内核/工具/插件装配
    includes(
        sharedCoreServicesAndToolsModule(
            filesDir = { androidContext().filesDir },
            cacheDir = { androidContext().cacheDir },
            platformTools = { fDir, uploadDir, cDir ->
                googleTools(
                    context = androidContext(),
                    bases = listOf(fDir, uploadDir),
                    media = get(localBackend),
                    messages = get(localBackend),
                ) +
                    webGrabTools(androidContext()) +
                    browserTools(get(), androidContext()) +
                    mobileTools(get(), get(), get(), File(cDir, "mobile_screenshot"), getOrNull(), getOrNull())
            },
            localQualifier = localBackend,
        ),
        chatModule, settingsModule, providerModule, assistantModule, dataDetailsModule, dataManageModule,
        toolAndroidModule(localBackend), knowledgeModule, workenvAndroidModule, memoryModule, mobileModule, toolsModule,
        netcaptureModule, logcatModule, presetModule, regexModule, userProfileModule,
        knowledgeFeatureModule, workenvFeatureModule, memoryFeatureModule, homeModule, petsModule,
        dataBackupAndroidModule, globalConfigModule, voiceModule,
        automationModule(localBackend, managedScope = { get<com.mine.mio.core.assembly.MioCoreScopes>().runtimeScope }),
        agentRuntimeModule(localBackend),
        pluginRuntimeModule(localBackend),
        automationFeatureModule,
        skillFeatureModule,
    )
}

package com.mine.mio.di

import com.mine.mio.core.browser.AndroidBrowserBackend
import com.mine.mio.core.browser.BrowserSession
import com.mine.mio.core.color.AndroidColorCatalogFacade
import com.mine.mio.core.designsystem.theme.ColorCatalogFacade
import com.mine.mio.core.designsystem.theme.style.DevStylePackController
import com.mine.mio.core.designsystem.theme.style.packs.MioBuiltInStylePacks
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.mobile.AndroidDeviceBackend
import com.mine.mio.core.mobile.di.mobileModule
import com.mine.mio.core.model.HostPlatform
import com.mine.mio.core.container.android.containerAndroidModule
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
import com.mine.mio.feature.container.di.containerFeatureModule
import com.mine.mio.infra.ColdStartBootstrapCoordinator
import com.mine.mio.infra.ColdStartBootstrapStore
import com.mine.mio.infra.SharedPreferencesBootstrapStore
import com.mine.mio.notify.AgentLiveUpdateCoordinator
import com.mine.mio.notify.AgentLiveUpdateRenderer
import com.mine.mio.platform.rustcore.AndroidRustHostBridge
import com.mine.mio.platform.rustcore.RustEmbeddedRuntime
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val appModule = module {
    single<HostPlatform> { HostPlatform.ANDROID }
    single<ColorCatalogFacade> { AndroidColorCatalogFacade }
    single<DevStylePackController> { MioBuiltInStylePacks.devController() }
    // 冷启动引导印记与连续崩溃自愈看门狗（显式 Lambda 装配，避免反射注入默认参陷阱）
    single<ColdStartBootstrapStore> { SharedPreferencesBootstrapStore(androidContext()) }
    single { ColdStartBootstrapCoordinator(get()) }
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
            activeNodeId = get<com.mine.mio.core.domain.ChatSelection>().activeNodeId,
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
            activeNodeId = get<com.mine.mio.core.domain.ChatSelection>().activeNodeId,
        )
    }
    viewModel { VideoProfilesViewModel(repository = get<MioApi>().media.videoProfiles) }
    // Android WebView 浏览器会话（供 Rust AndroidRustHostBridge 回调）
    single { BrowserSession() }
    // Android 原生内嵌 Rust 内核运行时与宿主平台插头回调桥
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
                    privilegedShell = koin.get(),
                    virtualDisplay = koin.getOrNull(),
                )
            },
            containerCapsProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.containerCapabilities(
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
            containerEnvStatusProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.containerEnvStatus(
                    engine = koin.get(),
                    filesDir = ctx.filesDir,
                )
            },
            containerRuntimeProvider = { koin.get<com.mine.mio.core.container.ContainerEngine>().containerRuntime },
            rootfsDirProvider = { containerId ->
                com.mine.mio.server.AndroidProotSandboxResolver.resolveContainerRootfsDir(
                    engine = koin.get(),
                    containerId = containerId,
                )
            },
            hostFsProvider = {
                com.mine.mio.server.AndroidProotSandboxResolver.createHostFsDelegate(
                    engine = koin.get(),
                )
            },
            containerCapabilityDetailProvider = { koin.get<com.mine.mio.core.container.ContainerEngine>().probe.get() },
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
            workloadUpdater = { turns, subagents, bgJobs ->
                com.mine.mio.infra.MioDaemonService.updateTransientWorkload(ctx, turns, subagents, bgJobs)
            },
        )
    }
    // 后台流体云（Android 16 原生 Live Updates + 就地工具审批，聊天与桌宠统一覆盖）
    single {
        val api = get<MioApi>()
        val notifyScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var coordinatorRef: AgentLiveUpdateCoordinator? = null
        val app = androidContext() as android.app.Application
        val settingsRepository = get<com.mine.mio.core.domain.repository.SettingsRepository>()
        val renderer = AgentLiveUpdateRenderer(
            app = app,
            scope = notifyScope,
            resolveAccentColors = {
                com.mine.mio.MioApp.resolveCurrentNotificationAccentColors(app, settingsRepository)
            },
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
    // 各 feature 的 ViewModel 装配 + Android 原生硬件插头（PRoot 工作区、无障碍/截屏设备、保活与权限网关）
    includes(
        chatModule, settingsModule, providerModule, assistantModule, dataDetailsModule, dataManageModule,
        containerAndroidModule, mobileModule, toolsModule,
        netcaptureModule, logcatModule, presetModule, regexModule, userProfileModule,
        knowledgeFeatureModule, containerFeatureModule, memoryFeatureModule, homeModule, petsModule,
        globalConfigModule, voiceModule,
        agentRuntimeModule,
        automationFeatureModule,
        skillFeatureModule,
    )
}

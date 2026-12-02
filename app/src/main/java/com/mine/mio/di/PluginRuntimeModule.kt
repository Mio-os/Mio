package com.mine.mio.di

import com.mine.mio.core.assembly.sharedPluginAndSkillModule
import com.mine.mio.core.domain.repository.MobileStatusRepository
import com.mine.mio.core.domain.repository.PetSettingsRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.tool.PluginHostPlatformBridge
import com.mine.mio.core.domain.tool.PluginMobileStatusDto
import com.mine.mio.core.domain.tool.PluginPetSettingsDto
import com.mine.mio.core.domain.tool.PluginSystemPermissionsDto
import com.mine.mio.core.domain.tool.PluginThemeDto
import com.mine.mio.core.model.PetBinding
import com.mine.mio.core.model.PetSettings
import com.mine.mio.core.model.PetSize
import com.mine.mio.core.plugin.AndroidJsSandboxEngine
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.infra.MioDaemonService
import kotlinx.coroutines.flow.first
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

// Android 端插件宿主装配薄壳：跨平台管理器与 mio.* API 完全复用 core:assembly，仅注入 Jetpack V8 沙箱、保活同步与 Android 平台能力桥。
internal fun pluginRuntimeModule(localQualifier: Qualifier? = null): Module = module {
    single<PluginJsEngine> { AndroidJsSandboxEngine(androidContext()) }
    includes(
        sharedPluginAndSkillModule(
            filesDir = { androidContext().filesDir },
            onActivePluginsChanged = { count -> MioDaemonService.sync(androidContext(), count) },
            localQualifier = localQualifier,
            platformBridge = {
                AndroidPluginHostPlatformBridge(
                    systemPermissions = get(),
                    mobileStatus = get(),
                    petSettings = getOrNull(),
                    settingsProvider = {
                        getOrNull<SettingsRepository>(localQualifier) ?: getOrNull()
                    },
                )
            },
        ),
    )
}

internal class AndroidPluginHostPlatformBridge(
    private val systemPermissions: SystemPermissionGateway,
    private val mobileStatus: MobileStatusRepository,
    private val petSettings: PetSettingsRepository? = null,
    private val settingsProvider: () -> SettingsRepository? = { null },
) : PluginHostPlatformBridge {

    override suspend fun getSystemPermissions(): PluginSystemPermissionsDto {
        val s = systemPermissions.snapshot()
        return PluginSystemPermissionsDto(
            notificationAllowed = s.notificationAllowed,
            batteryOptimizationIgnored = s.batteryOptimizationIgnored,
            overlayGranted = s.overlayGranted,
            allFilesGranted = s.allFilesGranted,
            cameraGranted = s.cameraGranted,
            recordAudioGranted = s.recordAudioGranted,
            locationGranted = s.locationGranted,
            shizukuInstalled = s.shizukuInstalled,
        )
    }

    override suspend fun getMobileStatus(): PluginMobileStatusDto = PluginMobileStatusDto(
        accessibilityEnabled = mobileStatus.accessibilityEnabled.first(),
        captureReady = mobileStatus.captureReady.first(),
        adbState = mobileStatus.adbState.first().name.lowercase(),
    )

    override suspend fun getPetSettings(): PluginPetSettingsDto {
        val repo = petSettings ?: return PluginPetSettingsDto(
            assistantId = null, sessionId = null, modelPath = null,
            size = PetSettings().size.name.lowercase(),
            autoRoam = false, ttsProfileId = null, autoSpeak = false, showInApp = false, showOutsideApp = false,
        )
        val s = repo.settings.first()
        return PluginPetSettingsDto(
            assistantId = s.binding?.assistantId,
            sessionId = s.binding?.sessionId,
            modelPath = s.modelPath,
            size = s.size.name.lowercase(),
            autoRoam = s.autoRoam,
            ttsProfileId = s.speech.ttsProfileId,
            autoSpeak = s.speech.autoSpeak,
            showInApp = s.showInApp,
            showOutsideApp = s.showOutsideApp,
        )
    }

    override suspend fun updatePetSettings(patch: PluginPetSettingsDto): PluginPetSettingsDto {
        val repo = petSettings ?: throw UnsupportedOperationException("当前节点未启用桌宠设置")
        patch.assistantId?.trim()?.takeIf { it.isNotEmpty() }?.let { aid ->
            repo.bind(PetBinding(aid, patch.sessionId?.trim()?.ifBlank { null }))
        }
        patch.modelPath?.let { repo.selectModel(it.trim().ifBlank { null }) }
        PetSize.entries.firstOrNull { it.name.equals(patch.size.trim(), ignoreCase = true) }
            ?.let { repo.setSize(it) }
        repo.setAutoRoam(patch.autoRoam)
        patch.ttsProfileId?.let { repo.bindTts(it.trim().ifBlank { null }) }
        repo.setAutoSpeak(patch.autoSpeak)
        repo.setShowInApp(patch.showInApp)
        repo.setShowOutsideApp(patch.showOutsideApp)
        return getPetSettings()
    }

    override suspend fun getTheme(): PluginThemeDto {
        val t = settingsProvider()?.themeSettings?.first()
        return if (t != null) {
            PluginThemeDto(t.colorMode.name.lowercase(), t.themeId, t.dynamicColor)
        } else {
            PluginThemeDto("system", "default", false)
        }
    }
}

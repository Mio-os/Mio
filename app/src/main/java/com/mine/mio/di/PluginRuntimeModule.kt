package com.mine.mio.di

import com.mine.mio.core.assembly.sharedPluginAndSkillModule
import com.mine.mio.core.plugin.AndroidJsSandboxEngine
import com.mine.mio.core.plugin.PluginJsEngine
import com.mine.mio.infra.MioDaemonService
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

// Android 端插件宿主装配薄壳：跨平台管理器与 mio.* API 完全复用 core:assembly，仅注入 Jetpack V8 沙箱与前台保活同步。
internal fun pluginRuntimeModule(localQualifier: Qualifier? = null): Module = module {
    single<PluginJsEngine> { AndroidJsSandboxEngine(androidContext()) }
    includes(
        sharedPluginAndSkillModule(
            filesDir = { androidContext().filesDir },
            onActivePluginsChanged = { count -> MioDaemonService.sync(androidContext(), count) },
            localQualifier = localQualifier,
        ),
    )
}

internal val pluginRuntimeModule: Module
    get() = pluginRuntimeModule(localQualifier = null)

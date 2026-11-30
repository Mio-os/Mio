package com.mine.mio.di

import com.mine.mio.core.assembly.sharedAgentRuntimeModule
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.infra.KeepAliveControlImpl
import com.mine.mio.infra.SystemPermissionGatewayImpl
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.dsl.module

// Android 端 Agent 运行时装配薄壳：跨平台内核完全复用 core:assembly，仅保留保活与系统权限适配器。
internal fun agentRuntimeModule(localQualifier: Qualifier? = null): Module = module {
    includes(sharedAgentRuntimeModule(filesDir = { androidContext().filesDir }, localQualifier = localQualifier))
    single {
        KeepAliveControlImpl(androidContext()) {
            get<PluginRuntimeStatusProvider>(localQualifier)
                .statuses.value.values.count { it.state == PluginRuntimeStatus.State.RUNNING }
        }
    }
    single<KeepAliveControl> { get<KeepAliveControlImpl>() }
    single<SystemPermissionGateway> { SystemPermissionGatewayImpl(androidContext(), get()) }
}

internal val agentRuntimeModule: Module
    get() = agentRuntimeModule(localQualifier = null)

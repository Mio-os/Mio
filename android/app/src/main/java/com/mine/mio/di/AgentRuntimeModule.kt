package com.mine.mio.di

import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.repository.SystemPermissionGateway
import com.mine.mio.core.domain.tool.KeepAliveControl
import com.mine.mio.core.domain.tool.PluginRuntimeStatus
import com.mine.mio.infra.KeepAliveControlImpl
import com.mine.mio.infra.SystemPermissionGatewayImpl
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

// Android 端系统保活与权限网关装配。
internal val agentRuntimeModule: Module = module {
    single {
        KeepAliveControlImpl(androidContext()) {
            if (get<com.mine.mio.core.remote.BackendRouter>().nodeStore.activeNodeId.value !=
                com.mine.mio.core.server.api.LOCAL_NODE_ID
            ) {
                null
            } else {
                get<MioApi>().tools.pluginRuntimeStatus
                    .statuses.value.values.count { it.state == PluginRuntimeStatus.State.RUNNING }
            }
        }
    }
    single<KeepAliveControl> { get<KeepAliveControlImpl>() }
    single<SystemPermissionGateway> { SystemPermissionGatewayImpl(androidContext(), get()) }
}

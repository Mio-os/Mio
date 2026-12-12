package com.mine.mio.core.assembly

import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.SwitchableWorkspaceRebinder
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * 全端唯一单总插座的精简 Koin 出口（已清除全部 69 条零散仓储兼容胶水）：
 * - 全部 UI 页面与外部宿主统一只注入 [MioApi]（或 7 大领域子门面 / [MioClient]），严禁回退散落仓储注入；
 * - 底层由 [BackendRouter.socket] 承接同进程 JVM、本机 Rust FFI 或远端 HTTP/SSE 节点热切。
 */
fun mioClientPortBindingsModule(
    localQualifier: Qualifier = named("local_backend"),
): Module = module {
    single<MioClient> { get<BackendRouter>().socket }
    single<MioApi> { get<BackendRouter>().socket }
    single<MioChatPorts> { get<BackendRouter>().socket.chat }
    single<MioAgentPorts> { get<BackendRouter>().socket.agent }
    single<MioAssetPorts> { get<BackendRouter>().socket.assets }
    single<MioAutomationPorts> { get<BackendRouter>().socket.automation }
    single<MioDomainToolPorts> { get<BackendRouter>().socket.tools }
    single<MioMediaPorts> { get<BackendRouter>().socket.media }
    single<MioSystemPorts> { get<BackendRouter>().socket.system }
    single<WorkspaceRebinder> { SwitchableWorkspaceRebinder(get(), get(localQualifier)) }
}

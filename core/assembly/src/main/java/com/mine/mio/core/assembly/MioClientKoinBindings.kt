package com.mine.mio.core.assembly

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.api.MioAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts
import com.mine.mio.core.domain.assistant.AssistantDeletion
import com.mine.mio.core.domain.command.SlashCommandRegistry
import com.mine.mio.core.domain.generation.AdvancedImageGenerationService
import com.mine.mio.core.domain.generation.SimpleImageGenerationService
import com.mine.mio.core.domain.greeting.GreetingSeeder
import com.mine.mio.core.domain.session.HistoryMessages
import com.mine.mio.core.domain.session.HistoryRuns
import com.mine.mio.core.domain.session.SessionConfigAccess
import com.mine.mio.core.domain.session.SessionHistoryQuery
import com.mine.mio.core.domain.workspace.WorkspaceRebinder
import com.mine.mio.core.plugin.PluginStore
import com.mine.mio.core.remote.BackendRouter
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.SwitchableWorkspaceRebinder
import org.koin.core.module.Module
import org.koin.core.qualifier.Qualifier
import org.koin.core.qualifier.named
import org.koin.dsl.module

/**
 * 全端唯一单总插座的 Koin 出口（零散落本机仓储与 JVM Room 漏口）：
 * - 全部 UI 页面与外部宿主统一只注入 [MioApi]（或 7 大领域子门面 / [MioClient]）；
 * - 面向 UI 的组合用例（选型、会话配置、开场白、删助手、生图、历史轨迹、插件仓、斜杠命令）统一以 [MioApi]/[MioClient] 装配，
 *   严禁在 Rust 主进程直嵌或远端模式下唤醒主进程 JVM Room 5 库或 `AgentRuntime`。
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
    single<PluginStore> { get<MioClient>().tools.plugins }
    single {
        val api = get<MioApi>()
        ChatSelection(api.chat.selection, api.chat.sessions)
    }
    single {
        val api = get<MioApi>()
        SessionConfigAccess(api.chat.sessions, api.chat.config, get())
    }
    single {
        val api = get<MioApi>()
        SimpleImageGenerationService(api.chat.models, api.chat.providers, api.media.imageGeneration)
    }
    single {
        val api = get<MioApi>()
        AdvancedImageGenerationService(api.media.advancedImageProfiles, api.media.advancedImageGeneration)
    }
    single {
        val api = get<MioApi>()
        GreetingSeeder(api.system.userProfile, api.chat.messages)
    }
    single {
        val api = get<MioApi>()
        AssistantDeletion(assistantRepo = api.chat.assistants, selection = get())
    }
    single<HistoryRuns> { MioApiHistoryRuns(get()) }
    single<HistoryMessages> { MioApiHistoryMessages(get()) }
    single {
        val api = get<MioApi>()
        SessionHistoryQuery(api.agent.sessionLogs, get(), get(), api.chat.sessions, api.chat.messages)
    }
    single<SlashCommandRegistry> { buildMioApiSlashCommandRegistry(get()) }
    single<WorkspaceRebinder> {
        val koin = getKoin()
        SwitchableWorkspaceRebinder(get()) { koin.get(localQualifier) }
    }
}

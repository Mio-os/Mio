package com.mine.mio.core.remote

import com.mine.mio.core.domain.api.MioAgentPorts as DomainAgentPorts
import com.mine.mio.core.domain.api.MioApi
import com.mine.mio.core.domain.api.MioAssetPorts as DomainAssetPorts
import com.mine.mio.core.domain.api.MioAutomationPorts as DomainAutomationPorts
import com.mine.mio.core.domain.api.MioChatPorts as DomainChatPorts
import com.mine.mio.core.domain.api.MioDomainToolPorts
import com.mine.mio.core.domain.api.MioMediaPorts as DomainMediaPorts
import com.mine.mio.core.domain.api.MioSystemPorts as DomainSystemPorts
import com.mine.mio.core.domain.repository.LinuxEnvRepository
import com.mine.mio.core.domain.repository.McpServerRepository
import com.mine.mio.core.domain.repository.ToolDescriptionRepository
import com.mine.mio.core.domain.repository.ToolSettingsRepository
import com.mine.mio.core.domain.repository.WebSearchRepository
import com.mine.mio.core.domain.repository.WebSearchSettingsRepository
import com.mine.mio.core.domain.tool.McpOAuthCoordinator
import com.mine.mio.core.domain.tool.McpToolRegistry
import com.mine.mio.core.domain.tool.PermissionEnvironmentSource
import com.mine.mio.core.domain.tool.PluginRuntimeStatusProvider
import com.mine.mio.core.domain.tool.ToolCatalog
import com.mine.mio.core.domain.tool.VercelGateway
import com.mine.mio.core.domain.workspace.WorkspaceSourcesInspector
import com.mine.mio.core.plugin.PluginStore

typealias MioChatPorts = DomainChatPorts
typealias MioAgentPorts = DomainAgentPorts
typealias MioAssetPorts = DomainAssetPorts
typealias MioAutomationPorts = DomainAutomationPorts
typealias MioMediaPorts = DomainMediaPorts
typealias MioSystemPorts = DomainSystemPorts

/**
 * 单总插座契约：继承纯领域总出口 [MioApi]，追加工具门面的 [PluginStore] 与节点生命周期 [AutoCloseable]。
 * 本机单进程直连插销（Embedded）与远端 HTTP/JSON+SSE 插销（Remote）实现同一契约；
 * UI 消费面只认 [MioApi]（或 [MioClient]），不感知底层传输。
 */
interface MioClient : MioApi, AutoCloseable {
    override val tools: MioToolPorts

    override fun close() = Unit
}

data class MioToolPorts(
    override val mcpServers: McpServerRepository,
    override val toolSettings: ToolSettingsRepository,
    override val toolDescriptions: ToolDescriptionRepository,
    override val webSearchSettings: WebSearchSettingsRepository,
    override val webSearch: WebSearchRepository,
    override val toolCatalog: ToolCatalog,
    override val vercelGateway: VercelGateway,
    override val mcpToolRegistry: McpToolRegistry,
    override val mcpOAuth: McpOAuthCoordinator,
    override val permissionEnvironments: PermissionEnvironmentSource,
    override val workspaceSources: WorkspaceSourcesInspector,
    val plugins: PluginStore,
    override val pluginRuntimeStatus: PluginRuntimeStatusProvider,
    override val linuxEnv: LinuxEnvRepository,
) : MioDomainToolPorts

/**
 * 静态插销实现：用于本机直连节点（`isRemote = false`）或远端 HTTP/SSE 节点（`isRemote = true`）。
 */
data class DirectMioClient(
    override val nodeId: String,
    override val isRemote: Boolean,
    override val chat: MioChatPorts,
    override val agent: MioAgentPorts,
    override val assets: MioAssetPorts,
    override val automation: MioAutomationPorts,
    override val tools: MioToolPorts,
    override val media: MioMediaPorts,
    override val system: MioSystemPorts,
    private val onClose: () -> Unit = {},
) : MioClient {
    override fun close() = onClose()
}

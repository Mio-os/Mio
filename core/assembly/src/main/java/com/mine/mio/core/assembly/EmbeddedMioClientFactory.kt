package com.mine.mio.core.assembly

import com.mine.mio.core.domain.observability.FlowTelemetryHub
import com.mine.mio.core.domain.observability.FlowTelemetrySource
import com.mine.mio.core.remote.DirectMioClient
import com.mine.mio.core.remote.MioAgentPorts
import com.mine.mio.core.remote.MioAssetPorts
import com.mine.mio.core.remote.MioAutomationPorts
import com.mine.mio.core.remote.MioChatPorts
import com.mine.mio.core.remote.MioClient
import com.mine.mio.core.remote.MioMediaPorts
import com.mine.mio.core.remote.MioSystemPorts
import com.mine.mio.core.remote.MioToolPorts
import com.mine.mio.core.server.api.LOCAL_NODE_ID
import org.koin.core.Koin
import org.koin.core.qualifier.Qualifier

/**
 * 全平台唯一的本机嵌入式插销构建器（取代分散在 Android / Desktop / 6 个集成测试中的重复装配）：
 * - Android 传入 `localQualifier = named("local_backend")`，严格锁定本机实现、绝不回退至未限定代理；
 * - 桌面直连与服务端测试传入 `localQualifier = null`，直接解析 Koin 本机绑定。
 */
fun embeddedMioClientFromKoin(
    koin: Koin,
    localQualifier: Qualifier? = null,
    nodeId: String = LOCAL_NODE_ID,
): MioClient = DirectMioClient(
    nodeId = nodeId,
    isRemote = false,
    chat = MioChatPorts(
        providers = koin.get(localQualifier),
        models = koin.get(localQualifier),
        assistants = koin.get(localQualifier),
        sessions = koin.get(localQualifier),
        messages = koin.get(localQualifier),
        config = koin.get(localQualifier),
        selection = koin.get(localQualifier),
        sessionFork = koin.get(localQualifier),
        sessionSend = koin.get(localQualifier),
        sessionLifecycle = koin.get(localQualifier),
    ),
    agent = MioAgentPorts(
        commands = koin.get(localQualifier),
        queries = koin.get(localQualifier),
        interactions = koin.get(localQualifier),
        presentation = koin.get(localQualifier),
        timelineUpdates = koin.get(localQualifier),
        permissions = koin.get(localQualifier),
        todos = koin.get(localQualifier),
        sessionLogs = koin.get(localQualifier),
        backgroundJobs = koin.get(localQualifier),
    ),
    assets = MioAssetPorts(
        workEnvs = koin.get(localQualifier),
        workspaces = koin.get(localQualifier),
        workEnvFiles = koin.get(localQualifier),
        knowledgeBases = koin.get(localQualifier),
        knowledgeIndex = koin.get(localQualifier),
        memory = koin.get(localQualifier),
        presets = koin.get(localQualifier),
        regexes = koin.get(localQualifier),
        regexGroups = koin.get(localQualifier),
        skills = koin.get(localQualifier),
        attachments = koin.get(localQualifier),
        nodeFiles = koin.get(localQualifier),
    ),
    automation = MioAutomationPorts(
        automations = koin.get(localQualifier),
        manualAutomation = koin.get(localQualifier),
        resultNotices = koin.get(localQualifier),
    ),
    tools = MioToolPorts(
        mcpServers = koin.get(localQualifier),
        toolSettings = koin.get(localQualifier),
        toolDescriptions = koin.get(localQualifier),
        webSearchSettings = koin.get(localQualifier),
        webSearch = koin.get(localQualifier),
        toolCatalog = koin.get(localQualifier),
        vercelGateway = koin.get(localQualifier),
        mcpToolRegistry = koin.get(localQualifier),
        mcpOAuth = koin.get(localQualifier),
        permissionEnvironments = koin.get(localQualifier),
        workspaceSources = koin.get(localQualifier),
        plugins = koin.get(localQualifier),
        pluginRuntimeStatus = koin.get(localQualifier),
        linuxEnv = koin.get(localQualifier),
    ),
    media = MioMediaPorts(
        library = koin.get(localQualifier),
        voiceProfiles = koin.get(localQualifier),
        asr = koin.get(localQualifier),
        tts = koin.get(localQualifier),
        geminiVoices = koin.get(localQualifier),
        advancedImageProfiles = koin.get(localQualifier),
        videoProfiles = koin.get(localQualifier),
        imageGeneration = koin.get(localQualifier),
        advancedImageGeneration = koin.get(localQualifier),
        comfyDefinitions = koin.get(localQualifier),
        comfyProfileTest = koin.get(localQualifier),
        comfyImageJobs = koin.get(localQualifier),
        videoGeneration = koin.get(localQualifier),
    ),
    system = MioSystemPorts(
        userProfile = koin.get(localQualifier),
        usageStats = koin.get(localQualifier),
        storageStats = koin.get(localQualifier),
        remoteModels = koin.get(localQualifier),
        chatStream = koin.get(localQualifier),
        dataBackup = koin.get(localQualifier),
        storageCleaner = koin.get(localQualifier),
        networkLogs = koin.get(localQualifier),
        flowTelemetry = koin.getOrNull<FlowTelemetrySource>(localQualifier) ?: FlowTelemetryHub.shared,
    ),
)

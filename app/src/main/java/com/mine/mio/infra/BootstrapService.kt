package com.mine.mio.infra

import com.mine.mio.core.automation.engine.AutomationOrchestrator
import com.mine.mio.core.automation.trigger.TimeTriggerEngine
import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.runtime.AgentRuntime
import com.mine.mio.core.runtime.HeadlessBootstrap
import com.mine.mio.core.runtime.SubagentSupervisor
import kotlinx.coroutines.flow.first

// 应用启动引导薄壳：委托 core:runtime 公共 HeadlessBootstrap，挂接 Android 侧自动化与后台投递初始化。
class BootstrapService(
    providerRepo: ProviderRepository,
    assistantRepo: AssistantRepository,
    presetRepo: PresetRepository,
    sessionRepo: SessionRepository,
    settingsRepo: SettingsRepository,
    selection: ChatSelection,
    selectionStore: SelectionStore,
    memoryExtraction: MemoryExtractionPort,
    automationRepo: AutomationRepository,
    private val automationOrchestrator: AutomationOrchestrator,
    private val timeTriggerEngine: TimeTriggerEngine,
    runtime: AgentRuntime,
    subagentSupervisor: SubagentSupervisor? = null,
    private val startBackgroundDelivery: () -> Unit,
) {
    private val delegate = HeadlessBootstrap(
        providerRepo = providerRepo,
        assistantRepo = assistantRepo,
        presetRepo = presetRepo,
        sessionRepo = sessionRepo,
        shouldRestoreLastSession = { settingsRepo.preferenceSettings.first().restoreLastSession },
        selection = selection,
        selectionStore = selectionStore,
        memoryExtraction = memoryExtraction,
        automationRepo = automationRepo,
        runtime = runtime,
        subagentSupervisor = subagentSupervisor,
        onRuntimeReady = {
            startBackgroundDelivery()
            automationOrchestrator.reconcileDeliveries()
            timeTriggerEngine.start()
            automationOrchestrator.evaluateRoundsColdStart()
        },
    )

    suspend fun run() = delegate.run()
}

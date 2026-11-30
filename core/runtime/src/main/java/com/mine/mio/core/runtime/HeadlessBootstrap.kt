package com.mine.mio.core.runtime

import com.mine.mio.core.domain.ChatSelection
import com.mine.mio.core.domain.MaintenanceGate
import com.mine.mio.core.domain.memory.MemoryExtractionPort
import com.mine.mio.core.domain.prompt.preset.BuiltinPresetSeeder
import com.mine.mio.core.domain.repository.AssistantRepository
import com.mine.mio.core.domain.repository.AutomationRepository
import com.mine.mio.core.domain.repository.PresetRepository
import com.mine.mio.core.domain.repository.ProviderRepository
import com.mine.mio.core.domain.repository.SelectionStore
import com.mine.mio.core.domain.repository.SessionRepository
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.Assistant
import com.mine.mio.core.model.DEFAULT_ASSISTANT_ID
import com.mine.mio.core.model.MEMORY_CONSOLIDATION_TASK_ID
import com.mine.mio.core.model.Provider
import com.mine.mio.core.model.ProviderType
import com.mine.mio.core.model.StartupSnapshot
import com.mine.mio.core.model.log.MineLog
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.mine.mio.core.domain.coroutines.runSuspendCatching

/**
 * 跨平台无头启动引导（Android :app 与桌面/服务器 :server 共用唯一真相）：
 * 首次幂等播种内置提供商 / 默认助手 / 默认预设（含内置记忆提取预设）+ 选中指针权威纠偏 + 派生会话清扫。
 */
class HeadlessBootstrap(
    private val providerRepo: ProviderRepository,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val sessionRepo: SessionRepository,
    private val settingsRepo: SettingsRepository,
    private val selection: ChatSelection,
    private val selectionStore: SelectionStore,
    private val memoryExtraction: MemoryExtractionPort,
    private val automationRepo: AutomationRepository,
    private val runtime: AgentRuntime,
    private val subagentSupervisor: SubagentSupervisor? = null,
    private val onRuntimeReady: suspend () -> Unit = {},
) {
    suspend fun run(waitForSeeding: Boolean = false) = coroutineScope {
        if (MaintenanceGate.isActive()) return@coroutineScope
        val modelId = async { selectionStore.modelId.first() }
        val assistantId = async { selectionStore.assistantId.first() }
        val sessionId = async { selectionStore.sessionId.first() }
        val restoreLastSession = async { settingsRepo.preferenceSettings.first().restoreLastSession }

        val seeding = launch {
            seedProviders()
            BuiltinPresetSeeder.seed(presetRepo)
            if (assistantRepo.assistantsNow().isEmpty()) {
                BuiltinSeeds.assistants.forEach { assistantRepo.upsert(it) }
            }
            // 清理早期版本遗留的内置「记忆沉淀」自动化行，记忆提取已独立归属记忆页配置。
            runSuspendCatching { automationRepo.delete(MEMORY_CONSOLIDATION_TASK_ID) }
                .onFailure { MineLog.w("Automation", "清理旧内置记忆沉淀任务失败", it as? Exception) }
            runtime.awaitReady()
            runSuspendCatching { subagentSupervisor?.reconcileLostOnStartup() }
                .onFailure { MineLog.w("Subagent", "冷启动子代理状态对账失败", it as? Exception) }
            onRuntimeReady()
        }

        val mid = modelId.await()
        val aid = assistantId.await()
        val sid = sessionId.await()
        val restore = restoreLastSession.await()

        mid.takeIf { it.isNotBlank() }?.let { selection.selectModel(it) }
        if (aid.isNotBlank() && assistantRepo.getById(aid) != null) {
            selection.restoreAssistant(aid)
        } else {
            selection.revokePrimedAssistant()
        }

        if (selection.currentAssistantId.value.isBlank()) {
            seeding.join()
            assistantRepo.assistantsNow().firstOrNull()?.let { first ->
                selection.restoreAssistant(first.id)
                selectionStore.setAssistantId(first.id)
            }
        }

        if (restore && sid.isNotBlank()) {
            val session = sessionRepo.getById(sid)
            if (session != null && session.assistantId == selection.currentAssistantId.value) {
                selection.restoreSession(sid)
            } else {
                selection.revokePrimedSession()
                selectionStore.setSessionId("")
            }
        } else {
            selection.revokePrimedSession()
        }

        selectionStore.syncStartupMirror(
            StartupSnapshot(mid, selection.currentAssistantId.value, selection.selectedSessionId.value.orEmpty(), restore),
        )

        if (waitForSeeding) {
            seeding.join()
        }

        launch {
            runSuspendCatching { sessionRepo.sweepOrphanChildren() }
                .onFailure { MineLog.w("Subagent", "启动孤儿扫除失败", it as? Exception) }
        }
        launch {
            runSuspendCatching {
                val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
                sessionRepo.sweepDerivedSessions(cutoff)
                memoryExtraction.sweepExpired(cutoff)
            }.onFailure { MineLog.w("MemoryExtract", "TTL 清扫失败", it as? Exception) }
        }
        launch {
            runSuspendCatching { sessionRepo.sweepEmptySessions(listOfNotNull(selection.selectedSessionId.value)) }
                .onFailure { MineLog.w("P9", "空会话扫除失败", it as? Exception) }
        }
    }

    private suspend fun seedProviders() {
        if (providerRepo.providers.first().isEmpty()) {
            BuiltinSeeds.providers.forEach { providerRepo.upsert(it) }
        }
    }

    private object BuiltinSeeds {
        val providers = listOf(
            Provider("p2", "Claude", ProviderType.Claude, baseUrl = ProviderType.Claude.defaultBaseUrl, path = ProviderType.Claude.defaultPath),
            Provider("p1", "OpenAI", ProviderType.OpenAI, baseUrl = ProviderType.OpenAI.defaultBaseUrl, path = ProviderType.OpenAI.defaultPath),
            Provider("p3", "Gemini", ProviderType.Google, enabled = false, baseUrl = ProviderType.Google.defaultBaseUrl, path = ProviderType.Google.defaultPath),
            Provider("p4", "DeepSeek", ProviderType.OpenAI, baseUrl = "https://api.deepseek.com", path = ProviderType.OpenAI.defaultPath),
        )
        val assistants = listOf(
            Assistant(DEFAULT_ASSISTANT_ID, "默认助手", "默", modelId = ""),
        )
    }
}

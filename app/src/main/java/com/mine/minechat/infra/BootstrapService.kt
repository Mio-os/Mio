package com.mine.minechat.infra

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.PLUGIN_DEV_PRESET_ID
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.model.MEMORY_GLOBAL_PRESET_ID
import com.mine.minechat.core.model.MEMORY_PRESET_ID
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.SYSTEM_ASSISTANT_ID
import com.mine.minechat.core.model.ZCODE_PRESET_ID
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.prompt.preset.DevPresets
import com.mine.minechat.core.domain.prompt.preset.MemoryPresets
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.AutomationRepository
import com.mine.minechat.core.model.AutomationAction
import com.mine.minechat.core.model.STORY_PRESET_ID
import com.mine.minechat.core.model.STORY_SCENE_TASK_ID
import com.mine.minechat.core.domain.repository.PresetRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// 应用启动引导：首次启动幂等播种内置数据并选中首个助手（唯一的「初始数据」入口）+ DataStore 权威纠偏。
// 播种走并行旁路，仅「从未选过助手」的兜底路径才等它
class BootstrapService(
    private val providerRepo: ProviderRepository,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val sessionRepo: SessionRepository,
    private val settingsRepo: SettingsRepository,
    private val selection: ChatSelection,
    private val selectionStore: SelectionStore,
    private val consolidationScheduler: MemoryConsolidationScheduler,
    private val automationRepo: AutomationRepository,
    private val automationOrchestrator: com.mine.minechat.core.automation.engine.AutomationOrchestrator,
    private val memoryRunner: com.mine.minechat.core.automation.engine.MemoryConsolidationRunner,
    private val timeTriggerEngine: com.mine.minechat.core.automation.trigger.TimeTriggerEngine,
) {
    suspend fun run() = coroutineScope {
        // 维护期（备份/恢复）跳过播种
        if (MaintenanceGate.isActive()) return@coroutineScope
        // 权威四读并行
        val modelId = async { selectionStore.modelId.first() }
        val assistantId = async { selectionStore.assistantId.first() }
        val sessionId = async { selectionStore.sessionId.first() }
        val restoreLastSession = async { settingsRepo.preferenceSettings.first().restoreLastSession }
        // 播种旁路：只服务首启「新聊天」态，不挡会话校验；判空须用 assistantsNow 直查（Flow 快照可能拿到写前旧值）
        val seeding = launch {
            seedProviders()
            seedBuiltinPreset()
            seedSystemAssistant()
            seedAutomationTasks()
            if (assistantRepo.assistantsNow().isEmpty()) {
                Builtin.assistants.forEach { assistantRepo.upsert(it) }
            }
            automationOrchestrator.registerRunner(memoryRunner)
            timeTriggerEngine.start()
            // Rounds 冷启补评（2026-11-09 v2：启动补漏 app_started 退役的替代语义——
            // 攒够 N 轮没来得及跑的，启动即补；旁路不挡冷启链）
            automationOrchestrator.evaluateRoundsColdStart()
        }
        val mid = modelId.await()
        val aid = assistantId.await()
        val sid = sessionId.await()
        val restore = restoreLastSession.await()
        // 权威回填镜像：DataStore 读出值整体覆盖 SP 镜像，下次启动预填即权威值
        selectionStore.syncStartupMirror(StartupSnapshot(mid, aid, sid, restore))
        // 权威纠偏·模型/助手：以 DataStore 为准覆盖预填值；aid 悬空时当空处理走兜底自愈
        mid.takeIf { it.isNotBlank() }?.let { selection.selectModel(it) }
        if (aid.isNotBlank() && assistantRepo.getById(aid) != null) selection.restoreAssistant(aid)
        // 兜底先行于会话校验：权威助手为空 = 等播种完选首个助手并持久化。
        // 顺序铁律：会话归属校验必须在助手解析之后，否则「助手键空」会被误判成归属不符
        if (selection.currentAssistantId.value.isBlank()) {
            seeding.join()
            // 取首个助手同样必须直查（assistantsNow），Flow 快照会拿到播种前空表
            assistantRepo.assistantsNow().firstOrNull()?.let { first ->
                selection.restoreAssistant(first.id)
                selectionStore.setAssistantId(first.id)
            }
        }
        // 权威纠偏·会话：指针存在 + 归属当前助手 + 开关开才恢复，否则撤销预填落懒播种新聊天态
        if (restore && sid.isNotBlank()) {
            val session = sessionRepo.getById(sid)
            if (session != null && session.assistantId == selection.currentAssistantId.value) {
                selection.restoreSession(sid)
            } else {
                selection.revokePrimedSession()
            }
        } else {
            selection.revokePrimedSession()
        }
        // 子代理孤儿扫除：进程死在半路的派发行开机清一次；旁路不挡冷启链
        launch {
            runCatching { sessionRepo.sweepOrphanChildren() }
                .onFailure { MineLog.w("Subagent", "启动孤儿扫除失败", it as? Exception) }
        }
        // 派生工件 TTL 扫除：过期子代理/记忆沉淀会话 + 过期沉淀 run 历史（24h 即弃线），旁路不挡冷启链
        launch {
            runCatching {
                consolidationScheduler.sweepDerived(System.currentTimeMillis() - MemoryConsolidationScheduler.DERIVED_TTL_MS)
            }.onFailure { MineLog.w("MemoryConsolidate", "TTL 清扫失败", it as? Exception) }
        }
        // 空会话扫除：急建「新聊天」被放弃的零消息行开机清一次；保留当前选中 + 60s 宽限线
        launch {
            runCatching { sessionRepo.sweepEmptySessions(listOfNotNull(selection.selectedSessionId.value)) }
                .onFailure { MineLog.w("P9", "空会话扫除失败", it as? Exception) }
        }
    }

    // 首次播种内置服务商（幂等：已有数据即跳过）
    private suspend fun seedProviders() {
        val existing = providerRepo.providers.first()
        if (existing.isEmpty()) {
            Builtin.providers.forEach { providerRepo.upsert(it) }
        }
    }

    // 播种系统代理（框架派发后台事务的公共锚，幂等：存在即跳过；列表/删除口已挡）
    private suspend fun seedSystemAssistant() {
        if (assistantRepo.getById(SYSTEM_ASSISTANT_ID) == null) {
            assistantRepo.upsert(Assistant(SYSTEM_ASSISTANT_ID, "系统代理", "系", modelId = ""))
        }
    }

    // 播种内置系统自动化任务（幂等）：记忆沉淀 = 子代理形态 × 记忆配方 × 全部范围 × Rounds(6)。
    // 2026-11-10：只补「行不存在」——配方 = 预设钉记忆沉淀预设 + 工具只开记忆组（数据可见），
    // 执行走 CHILD 派发命中注册 runner；触发器/执行类型/三件套都是详情页可改的面，启动不回写。
    private suspend fun seedAutomationTasks() {
        val knowledgeId = com.mine.minechat.core.model.BEFORE_RUN_KNOWLEDGE_TASK_ID
        if (automationRepo.getById(knowledgeId) == null) {
            val now = System.currentTimeMillis()
            automationRepo.upsert(
                com.mine.minechat.core.model.AutomationTask(
                    id = knowledgeId,
                    action = AutomationAction.KNOWLEDGE_RETRIEVE,
                    title = "回答前检索知识库",
                    prompt = "",
                    kind = com.mine.minechat.core.model.AutomationKind.SYSTEM,
                    enabled = false,
                    anchorType = "GLOBAL",
                    anchorId = "",
                    createdAt = now,
                    updatedAt = now,
                ),
            )
        }
        val imageId = com.mine.minechat.core.model.AFTER_RUN_IMAGE_TASK_ID
        if (automationRepo.getById(imageId) == null) {
            val now = System.currentTimeMillis()
            automationRepo.upsert(
                com.mine.minechat.core.model.AutomationTask(
                    id = imageId, action = AutomationAction.REPLY_IMAGE, title = "回答后自动生图", prompt = "",
                    kind = com.mine.minechat.core.model.AutomationKind.SYSTEM, enabled = false,
                    anchorType = "GLOBAL", anchorId = "", createdAt = now, updatedAt = now,
                ),
            )
        }
        if (automationRepo.getById(STORY_SCENE_TASK_ID) == null) {
            val now = System.currentTimeMillis()
            automationRepo.upsert(com.mine.minechat.core.model.AutomationTask(
                id = STORY_SCENE_TASK_ID,
                title = "小说场景记忆",
                prompt = "",
                kind = com.mine.minechat.core.model.AutomationKind.SYSTEM,
                action = AutomationAction.STORY_SCENE,
                anchorType = "GLOBAL",
                anchorId = "",
                presetId = STORY_PRESET_ID,
                createdAt = now,
                updatedAt = now,
            ))
        }
        val current = com.mine.minechat.core.automation.engine.MemoryConsolidationRunner.TASK_ID
        if (automationRepo.getById(current) == null) {
            automationRepo.upsert(memoryTask(now = System.currentTimeMillis()))
        }
    }

    // 记忆沉淀任务行（子代理形态 × GLOBAL 范围 × Rounds(6)；配方归数据：预设 = 记忆沉淀预设、
    // 工具只开记忆组；模型继承会话/系统）
    private fun memoryTask(now: Long) = com.mine.minechat.core.model.AutomationTask(
        id = com.mine.minechat.core.automation.engine.MemoryConsolidationRunner.TASK_ID,
        action = AutomationAction.MEMORY_CONSOLIDATE,
        title = "记忆沉淀",
        prompt = "整理对话记忆，把重要信息沉淀到记忆文件",
        kind = com.mine.minechat.core.model.AutomationKind.SYSTEM,
        triggers = listOf(com.mine.minechat.core.model.AutomationTrigger.Rounds(6)),
        anchorType = "GLOBAL",
        anchorId = "",
        execution = com.mine.minechat.core.model.ExecutionKind.CHILD,
        presetId = MEMORY_PRESET_ID,
        toolGroups = listOf(com.mine.minechat.core.domain.tool.MEMORY_TOOL_ID),
        createdAt = now,
        updatedAt = now,
    )

    // 播种内置预设（默认 / ZCode / 插件开发 / 记忆沉淀 / 全局记忆沉淀）：每次启动都查
    // （默认预设的存在是单组装路线兜底的结构前提），幂等
    private suspend fun seedBuiltinPreset() {
        seedPreset(BUILTIN_PRESET_ID, "默认预设") { DefaultPresetFactory.createMinimal() }
        // gen-ui 条目自愈（2026-11-12 A2UI 迁入；M2.3 收口产品规范口径）：缺 → 追加工厂形状；
        // 内容过期 → 整形为新工厂形状（gen-ui 内容 = 产品规范文档非用户个人内容——旧规范会继续教
        // 模型已退役的规则，同插件开发预设「过期形状自愈」先例，启动即覆盖）；enabled 位是用户
        // 选择不回写（开着就是开着）。
        presetRepo.getById(BUILTIN_PRESET_ID)?.let { existing ->
            val factoryContent = DefaultPresetFactory.genUiEntry(0).content
            val entries = existing.entries
            val refreshed = when {
                entries.none { it.identifier == "genUi" } ->
                    entries + DefaultPresetFactory.genUiEntry(entries.size)
                entries.any { it.identifier == "genUi" && it.content != factoryContent } ->
                    entries.map { e ->
                        if (e.identifier == "genUi") e.copy(content = factoryContent) else e
                    }
                else -> entries
            }
            if (refreshed != entries) {
                presetRepo.upsert(existing.copy(entries = refreshed))
            }
        }
        seedPreset(ZCODE_PRESET_ID, DevPresets.ZCODE_NAME) { DevPresets.createZcode() }
        presetRepo.getById(ZCODE_PRESET_ID)?.let { existing ->
            val updated = DevPresets.addWorkspaceEntries(existing)
            if (updated != existing) presetRepo.upsert(updated)
        }
        seedPreset(PLUGIN_DEV_PRESET_ID, DevPresets.PLUGIN_DEV_NAME) { DevPresets.createPluginDev() }
        // 插件开发预设形状自愈（2026-11-09 插件收窄为纯工具源）：旧形状带 pluginPages 条目（UI DSL 已退役）
        // = 过期规范会继续教模型写无效页面 ⇒ 整形为新工厂形状（该预设 = 产品规范文档，非用户个人内容）
        val pluginDev = presetRepo.getById(PLUGIN_DEV_PRESET_ID)
        if (pluginDev != null && pluginDev.entries.any { it.identifier == "pluginPages" }) {
            presetRepo.upsert(DevPresets.createPluginDev().copy(id = PLUGIN_DEV_PRESET_ID, name = DevPresets.PLUGIN_DEV_NAME))
        }
        seedPreset(STORY_PRESET_ID, "小说写作") { MemoryPresets.createStory() }
        seedPreset(MEMORY_PRESET_ID, "记忆沉淀") { MemoryPresets.createConversation() }
        seedPreset(MEMORY_GLOBAL_PRESET_ID, "全局记忆沉淀") { MemoryPresets.createGlobal() }
    }

    // 播种单枚内置预设：缺失补种 + 名称纠偏 + 形状自愈（marker 出结构槽 = 旧形状整形为新工厂形状）
    private suspend fun seedPreset(
        id: String,
        name: String,
        build: () -> com.mine.minechat.core.model.TavernPreset,
    ) {
        val existing = presetRepo.getById(id)
        if (existing == null) {
            presetRepo.upsert(build().copy(id = id, name = name))
            return
        }
        if (existing.name != name) presetRepo.upsert(existing.copy(name = name))
        if (existing.entries.any { it.marker && it.identifier !in DefaultPresetFactory.STRUCTURAL_MARKERS }) {
            presetRepo.upsert(build().copy(id = id, name = name))
        }
    }
}

// 内置初始数据：作为「首次播种」落库
private object Builtin {
    // 不内置模型：所有模型都走「自动获取 → 手动添加」流程；providers 列表顺序 = 初始 sort_order
    val providers = listOf(
        Provider("p2", "Claude", ProviderType.Claude, baseUrl = ProviderType.Claude.defaultBaseUrl, path = ProviderType.Claude.defaultPath),
        Provider("p1", "OpenAI", ProviderType.OpenAI, baseUrl = ProviderType.OpenAI.defaultBaseUrl, path = ProviderType.OpenAI.defaultPath),
        Provider("p3", "Gemini", ProviderType.Google, enabled = false, baseUrl = ProviderType.Google.defaultBaseUrl, path = ProviderType.Google.defaultPath),
        Provider("p4", "DeepSeek", ProviderType.OpenAI, baseUrl = "https://api.deepseek.com", path = ProviderType.OpenAI.defaultPath),
    )
    val assistants = listOf(
        // modelId 留空：不内置魔法默认模型，用户首次自行选择
        Assistant(DEFAULT_ASSISTANT_ID, "默认助手", "默", modelId = ""),
    )
}

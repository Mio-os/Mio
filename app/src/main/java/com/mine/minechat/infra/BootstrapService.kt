package com.mine.minechat.infra

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.repository.AssistantRepository
import com.mine.minechat.core.domain.repository.ProviderRepository
import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import com.mine.minechat.core.domain.repository.SettingsRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 应用启动引导：首次启动把内置服务商 + 默认助手播种入 Room（幂等：已有数据即跳过），并选中首个助手。
 * 列表数据源从 MockData 迁到 Repository 后，这里是唯一的「初始数据」入口。
 * 启动逻辑（2026-09-21）：设置 restoreLastSession 开 = 回到退出前会话（指针校验归属，失效落懒播种）；
 * 关 = 懒播种新聊天态；两态助手都恢复、都不建空会话。恢复走 restoreAssistant/restoreSession 纯内存回灌，
 * 不用 selectAssistant（其清空会话 + 异步抹指针，会与恢复值竞态互抹）。
 *
 * ⚠ 重点·职责转变（2026-09-21 冷启动提速，对齐 MR「先上屏、后纠偏」）：首帧身份已由
 * ChatSelection 构造期同步读 SP 镜像预填（见其 KDoc），本服务不再是「恢复的发起者」而是
 * **权威纠偏者**——读 DataStore 权威值 → 回填镜像（syncStartupMirror，覆盖升级首启空白/漂移）→
 * 解析助手（权威键，空则等播种兜底并持久化解析结果）→ 校验会话指针（存在 + 归属 + 开关开）：
 * 有效 restoreSession（与预填同值时 StateFlow 去重零开销）、失效 revokePrimedSession（只撤预填值，
 * 不踩期间用户新选中）。播种（服务商/内置助手）并行旁路：助手键非空的常规路径校验不等它，
 * 只有「从未显式切过助手」的兜底路径才 join 一次。
 */
class BootstrapService(
    private val providerRepo: ProviderRepository,
    private val assistantRepo: AssistantRepository,
    private val sessionRepo: SessionRepository,
    private val settingsRepo: SettingsRepository,
    private val selection: ChatSelection,
    private val selectionStore: SelectionStore,
) {
    suspend fun run() = coroutineScope {
        // 权威四读并行（DataStore 双文件冷首读互不排队）
        val modelId = async { selectionStore.modelId.first() }
        val assistantId = async { selectionStore.assistantId.first() }
        val sessionId = async { selectionStore.sessionId.first() }
        val restoreLastSession = async { settingsRepo.preferenceSettings.first().restoreLastSession }
        // 播种旁路：服务商 + 内置助手播种只服务首启「新聊天」态（Room 开库/迁移链校验重活
        // 全在这条支线上），不再挡会话校验——校验只依赖 DataStore 读 + sessionRepo 单查
        val seeding = launch {
            seedProviders()
            if (assistantRepo.assistants.first().isEmpty()) {
                Builtin.assistants.forEach { assistantRepo.upsert(it) }
            }
        }
        val mid = modelId.await()
        val aid = assistantId.await()
        val sid = sessionId.await()
        val restore = restoreLastSession.await()
        // 权威回填镜像：每次冷启动把 DataStore 读出值整体覆盖 SP 镜像，
        // 下次启动 ChatSelection 预填即权威值（升级后首启镜像空白也在此补齐）
        selectionStore.syncStartupMirror(StartupSnapshot(mid, aid, sid, restore))
        // 权威纠偏·模型/助手：以 DataStore 为准覆盖预填值（同值 StateFlow 去重，不触发重收集）
        mid.takeIf { it.isNotBlank() }?.let { selection.selectModel(it) }
        aid.takeIf { it.isNotBlank() }?.let { selection.restoreAssistant(it) }
        // 兜底先行于会话校验：权威助手为空（从未显式切过助手 = DataStore 助手键恒空，真机实证）=
        // 等播种完选首个助手（restore 纯内存，不落盘不清指针）；顺带把解析出的助手**持久化**，
        // 此后冷启动权威/镜像助手键非空，校验不再等播种支线。
        // ⚠ 重点顺序铁律：会话归属校验 MUST 在助手解析（权威或兜底）之后——校验比对的
        // currentAssistantId 此刻必须已定，先校验后兜底会把「助手键空」误判成归属不符、吞掉恢复。
        if (selection.currentAssistantId.value.isBlank()) {
            seeding.join()
            assistantRepo.assistants.first().firstOrNull()?.let { first ->
                selection.restoreAssistant(first.id)
                selectionStore.setAssistantId(first.id)
            }
        }
        // 权威纠偏·会话：指针非空 + 会话仍存在 + 归属当前助手 + 开关开，四条全过 = 预填有效，
        // restoreSession 幂等确认（与预填同值时 StateFlow 去重零开销）；
        // 任一不过 = 撤销预填回 null 落懒播种虚拟新聊天态（只撤预填值，不踩期间用户新选中）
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
    }

    /** 首次播种内置服务商（幂等：已有数据即跳过）。 */
    private suspend fun seedProviders() {
        val existing = providerRepo.providers.first()
        if (existing.isEmpty()) {
            Builtin.providers.forEach { providerRepo.upsert(it) }
        }
    }
}

/** 内置初始数据（原 MockData.providers / assistants，现作为「首次播种」落库）。 */
private object Builtin {
    // 不内置模型：初始为空，所有模型都走「自动获取 → 手动添加」流程
    // providers 的列表顺序 = 初始 sort_order（播种时逐条追加 0,1,2,3…）：
    // 首行 Claude / OpenAI，次行 Gemini / DeepSeek
    val providers = listOf(
        Provider("p2", "Claude", ProviderType.Claude, baseUrls = Provider.DEFAULT_BASE_URLS, paths = Provider.DEFAULT_PATHS),
        Provider("p1", "OpenAI", ProviderType.OpenAI, baseUrls = Provider.DEFAULT_BASE_URLS, paths = Provider.DEFAULT_PATHS),
        Provider("p3", "Gemini", ProviderType.Google, enabled = false, baseUrls = Provider.DEFAULT_BASE_URLS, paths = Provider.DEFAULT_PATHS),
        Provider("p4", "DeepSeek", ProviderType.OpenAI, baseUrls = Provider.DEFAULT_BASE_URLS + (ProviderType.OpenAI to "https://api.deepseek.com"), paths = Provider.DEFAULT_PATHS),
    )
    val assistants = listOf(
        // modelId 留空：模型主键已是 UUID，不内置任何魔法默认模型；用户首次自行选择（选择落 DataStore 持久）
        Assistant(DEFAULT_ASSISTANT_ID, "默认助手", "默", "你是 MineChat 的默认助手，请用简洁的中文回答用户的问题。", modelId = ""),
    )
}
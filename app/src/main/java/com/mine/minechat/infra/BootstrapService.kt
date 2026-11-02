package com.mine.minechat.infra

import com.mine.minechat.core.model.Assistant
import com.mine.minechat.core.model.BUILTIN_PRESET_ID
import com.mine.minechat.core.model.DEFAULT_ASSISTANT_ID
import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.StartupSnapshot
import com.mine.minechat.core.model.log.MineLog
import com.mine.minechat.core.domain.ChatSelection
import com.mine.minechat.core.domain.MaintenanceGate
import com.mine.minechat.core.domain.consolidation.MemoryConsolidationScheduler
import com.mine.minechat.core.domain.prompt.preset.DefaultPresetFactory
import com.mine.minechat.core.domain.repository.AssistantRepository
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

/**
 * 应用启动引导：首次启动把内置服务商 + 默认助手 + 内置默认预设播种入 Room（幂等：已有数据即跳过），并选中首个助手。
 * 列表数据源从 MockData 迁到 Repository 后，这里是唯一的「初始数据」入口。
 * 内置默认预设（[BUILTIN_PRESET_ID]，提示词模式路由 B4）：PRESET 模式的开箱即用载荷兜底 + 对拍基准——
 * 不可删除（仓储层防线）、只读（要改 = 复制一份）；内容源 = `DefaultPresetFactory`（它自「回落兜底」
 * 退役后作为播种数据源复活，消费路径仍零引用，见 st-boundary.md §1 第 5 条）。
 * 启动逻辑：设置 restoreLastSession 开 = 回到退出前会话（指针校验归属，失效落懒播种）；
 * 关 = 懒播种新聊天态；两态助手都恢复、都不建空会话。恢复走 restoreAssistant/restoreSession 纯内存回灌，
 * 不用 selectAssistant（其清空会话 + 异步抹指针，会与恢复值竞态互抹）。
 *
 * ⚠ 重点·职责转变：首帧身份已由
 * ChatSelection 构造期同步读 SP 镜像预填（见其 KDoc），本服务不再是「恢复的发起者」而是
 * **权威纠偏者**——读 DataStore 权威值 → 回填镜像（syncStartupMirror，覆盖升级首启空白/漂移）→
 * 解析助手（权威键非空**且未悬空**才回灌；空或指向已删助手 → 等播种兜底并持久化解析结果）→
 * 校验会话指针（存在 + 归属 + 开关开）：
 * 有效 restoreSession（与预填同值时 StateFlow 去重零开销）、失效 revokePrimedSession（只撤预填值，
 * 不踩期间用户新选中）。播种（服务商/内置助手）并行旁路：助手键非空的常规路径校验不等它，
 * 只有「从未显式切过助手」的兜底路径才 join 一次。
 */
class BootstrapService(
    private val providerRepo: ProviderRepository,
    private val assistantRepo: AssistantRepository,
    private val presetRepo: PresetRepository,
    private val sessionRepo: SessionRepository,
    private val settingsRepo: SettingsRepository,
    private val selection: ChatSelection,
    private val selectionStore: SelectionStore,
    private val consolidationScheduler: MemoryConsolidationScheduler,
) {
    suspend fun run() = coroutineScope {
        // 维护期（备份/恢复）跳过播种，避免与文件替换抢写。
        if (MaintenanceGate.isActive()) return@coroutineScope
        // 权威四读并行（DataStore 双文件冷首读互不排队）
        val modelId = async { selectionStore.modelId.first() }
        val assistantId = async { selectionStore.assistantId.first() }
        val sessionId = async { selectionStore.sessionId.first() }
        val restoreLastSession = async { settingsRepo.preferenceSettings.first().restoreLastSession }
        // 播种旁路：服务商 + 内置助手播种只服务首启「新聊天」态（Room 开库/迁移链校验重活
        // 全在这条支线上），不再挡会话校验——校验只依赖 DataStore 读 + sessionRepo 单查。
        // ⚠ 判断用 [AssistantRepository.assistantsNow] 直查（不是 Flow 快照）：Flow 值经 Room
        // invalidation 异步重发射，「刚写完就读」会拿到写前旧值（首启兜底读空跳过的真机定罪）。
        val seeding = launch {
            seedProviders()
            seedBuiltinPreset()
            if (assistantRepo.assistantsNow().isEmpty()) {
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
        // 权威纠偏·模型/助手：以 DataStore 为准覆盖预填值（同值 StateFlow 去重，不触发重收集）。
        // 助手悬空防护：aid 指向已删助手时当空处理 → 走下方兜底重选并落盘自愈，
        // 否则内存灌入悬空 id = 侧边栏兜底头像 + 发送静默吞消息（与首启卡死同症状的运行中入口）。
        mid.takeIf { it.isNotBlank() }?.let { selection.selectModel(it) }
        if (aid.isNotBlank() && assistantRepo.getById(aid) != null) selection.restoreAssistant(aid)
        // 兜底先行于会话校验：权威助手为空（首次安装从未选过助手 = 两个权威源均空）= 等播种完选首个
        // 助手（restore 空态必灌，见 ChatSelection 三态判据——用户先行碰过会话级操作也不挡灌入，
        // 根治旧「让位卡死」）；顺带把解析出的助手**持久化**，此后冷启动权威/镜像助手键
        // 非空，校验不再等播种支线。
        // ⚠ 重点顺序铁律：会话归属校验 MUST 在助手解析（权威或兜底）之后——校验比对的
        // currentAssistantId 此刻必须已定，先校验后兜底会把「助手键空」误判成归属不符、吞掉恢复。
        if (selection.currentAssistantId.value.isBlank()) {
            seeding.join()
            // 同上：join 只保证 upsert 事务提交，Flow 重发射是异步的 ⇒ 取首个助手必须直查
            // （assistantsNow），读 Flow 快照会拿到播种前空表 ⇒ 兜底整块静默跳过（首启卡死
            // 的第二根因，真机定罪——第一根因是 restoreAssistant 旧让位判据）。
            assistantRepo.assistantsNow().firstOrNull()?.let { first ->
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
        // 记忆沉淀触发⑤（M1，方案 D5）：启动补漏——进程被杀前没来得及整理的对话（7 天窗口）。
        // 旁路 + 15s 起跑宽限（首帧/播种/选区恢复优先，沉淀是模型调用级耗时活，不挡冷启链）。
        launch {
            delay(15_000)
            runCatching { consolidationScheduler.resumePending() }
                .onFailure { MineLog.w("MemoryConsolidate", "启动补漏失败", it as? Exception) }
        }
        // 子代理孤儿扫除：进程死在半路的派发行
        // （生成被杀、终稿消息未落 ⇒ 出生锚悬空）开机清一次；旁路不挡冷启链。
        launch {
            runCatching { sessionRepo.sweepOrphanChildren() }
                .onFailure { MineLog.w("Subagent", "启动孤儿扫除失败", it as? Exception) }
        }
        // P9 空行扫除：急建「新聊天」被放弃的尸体（零消息 MAIN 行）开机清一次；
        // 保留当前选中（此时已恢复/撤销完毕）+ 60s 宽限线（刚急建的行不误伤）。
        launch {
            runCatching { sessionRepo.sweepEmptySessions(listOfNotNull(selection.selectedSessionId.value)) }
                .onFailure { MineLog.w("P9", "空会话扫除失败", it as? Exception) }
        }
    }

    /** 首次播种内置服务商（幂等：已有数据即跳过）。 */
    private suspend fun seedProviders() {
        val existing = providerRepo.providers.first()
        if (existing.isEmpty()) {
            Builtin.providers.forEach { providerRepo.upsert(it) }
        }
    }

    /**
     * 播种内置默认预设（幂等：行在即跳过——随清库重建，本体不随版本覆盖用户手改的复制件）。
     * 与服务商/助手不同：**每次启动都查**（不只首启），因为它的「存在」是 PRESET 模式兜底的
     * 结构前提——被误删（绕过仓储防线直写 DB）= 开箱 ST 落空注入，启动自愈一次最稳。
     */
    private suspend fun seedBuiltinPreset() {
        // 旧播种名统一成「默认预设」——预设列表里它就是那条不可删的默认预设
        presetRepo.getById(BUILTIN_PRESET_ID)?.let { existing ->
            if (existing.name != "默认预设") presetRepo.upsert(existing.copy(name = "默认预设"))
        }
        if (presetRepo.getById(BUILTIN_PRESET_ID) == null) {
            presetRepo.upsert(
                // 内容源 = DefaultPresetFactory（12 槽位对齐 ST 默认），身份换 [BUILTIN_PRESET_ID]
                // （与 DEFAULT_ASSISTANT_ID="a1" 同款可读 id 风格；全零 UUID 是旧回落时代的 id，弃用）
                DefaultPresetFactory.create().copy(id = BUILTIN_PRESET_ID, name = "默认预设"),
            )
        }
    }
}

/** 内置初始数据（原 MockData.providers / assistants，现作为「首次播种」落库）。 */
private object Builtin {
    // 不内置模型：初始为空，所有模型都走「自动获取 → 手动添加」流程
    // providers 的列表顺序 = 初始 sort_order（播种时逐条追加 0,1,2,3…）：
    // 首行 Claude / OpenAI，次行 Gemini / DeepSeek
    val providers = listOf(
        Provider("p2", "Claude", ProviderType.Claude, baseUrl = ProviderType.Claude.defaultBaseUrl, path = ProviderType.Claude.defaultPath),
        Provider("p1", "OpenAI", ProviderType.OpenAI, baseUrl = ProviderType.OpenAI.defaultBaseUrl, path = ProviderType.OpenAI.defaultPath),
        Provider("p3", "Gemini", ProviderType.Google, enabled = false, baseUrl = ProviderType.Google.defaultBaseUrl, path = ProviderType.Google.defaultPath),
        Provider("p4", "DeepSeek", ProviderType.OpenAI, baseUrl = "https://api.deepseek.com", path = ProviderType.OpenAI.defaultPath),
    )
    val assistants = listOf(
        // modelId 留空：模型主键已是 UUID，不内置任何魔法默认模型；用户首次自行选择（选择落 DataStore 持久）
        Assistant(DEFAULT_ASSISTANT_ID, "默认助手", "默", "你是 MineChat 的默认助手，请用简洁的中文回答用户的问题。", modelId = ""),
    )
}
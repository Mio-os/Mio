package com.mine.minechat.core.domain

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 应用级「当前选中」状态：模型 / 助手 / 会话。
 * 列表数据走仓库（Room）；「当前指向哪一个」三者均落 DataStore（重启恢复）——
 * 会话指针持久供启动恢复「回到退出前会话」消费（受设置 restoreLastSession 开关门控，2026-09-21），
 * 恢复走 [restoreAssistant] / [restoreSession]（纯内存回灌，不触发清空/回写，避免与恢复值竞态互抹）。
 * 另有**内存级**「按助手寄存上次会话」（[lastSessionByAssistant]，2026-09-22）：切助手不再一律清空
 * 会话选中，而是恢复该助手上次停留的会话；本表不落盘 ⇒ 重启后只有「退出前那个助手」能恢复
 * （靠上面的持久指针，冷启动语义一字不变），其余助手落懒播种。
 * 由原 ChatStateService 拆分而来：列表数据交给 ProviderRepository / ModelRepository / AssistantRepository / SessionRepository，这里只留「选中」。
 * 原居 app/infra（包 com.mine.minechat.infra）；因被 model / chat 两个 feature 模块使用而 MUST 上提 core:domain（feature 不依赖 app）。
 *
 * ⚠ 重点·首帧同步预填（2026-09-21 冷启动提速，对齐 MR「路由组合期同步读 SP 定身份」模式）：
 * 构造期同步读 [SelectionStore.startupSnapshot]（SP 镜像，微型文件，主线程读毫秒级——
 * 与 MainActivity 的 themeSettingsSnapshot 同模式同预算）直接预填三指针，
 * **首帧即目标会话**（聊天页 collect 首个发射就是恢复的 sid，不再先摆「新聊天」占位等
 * Bootstrap 异步链跑完二次切换）。DataStore 仍是权威源：BootstrapService 读完权威值后
 * 校验纠偏（有效 → [restoreSession] 同值去重零开销；失效 → [revokePrimedSession] 精确撤销
 * 预填值），并 [SelectionStore.syncStartupMirror] 回填镜像。镜像漂移最坏 = 首帧闪一下错态后被纠偏。
 *
 * ⚠ 同值去重（2026-09-25）：[selectModel] / [setSession] 在「值未变」时**不写盘**，
 * 基准见 [persistedModelId] / [persistedSessionId] 的 KDoc（必须是「最近一次真正写盘成功的值」）。
 * 不动 [restoreSession]（persist=false）/ [revokePrimedSession] / Bootstrap 直连 store 的路径 ——
 * 它们要么本就不写盘，要么权威语义与去重无关。
 * 另：深链回跳（通知点进来）与用户的显式选中会让 bootstrap 纠偏整块让位，见 [selectionTouched]。
 *
 * ⚠ 落盘序（2026-09-26 性能债务 #13）：一切写盘走 [writes] 单队列、单消费者**串行**执行，
 * 落盘序恒等于调用序。详见 [writes] 的 KDoc（那里也写了为什么不用 Mutex / limitedParallelism）。
 */
class ChatSelection(
    private val store: SelectionStore,
    private val sessionRepo: SessionRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 落盘意图（见 [writes]）。值在**调用侧**取定，不在消费者里现读内存 —— 现读会把中间态一并跳过。 */
    private sealed interface Persist {
        /** 模型指针。 */
        data class Model(val id: String) : Persist

        /** 会话指针（只动会话键，助手键不碰）。 */
        data class Session(val id: String) : Persist

        /** 切助手：助手键 + 其寄存会话 [candidate]（归属校验在消费者内做，故与其它写同序）。 */
        data class Assistant(val id: String, val candidate: String) : Persist

        /** 深链回跳：助手 + 会话两值均已确定，一笔写齐。 */
        data class AssistantAndSession(val assistantId: String, val sessionId: String) : Persist
    }

    /**
     * 选中落盘的**唯一队列**（2026-09-26 性能债务 #13）。
     *
     * 病根：原先每处落盘各自 `scope.launch{}`，而 [scope] 是多线程 `Dispatchers.IO` ⇒ 两次快速切换
     * 派生出两个**并行竞争**的协程，落盘顺序与调用顺序无关：先发的可能后落，盘上最终留下的是用户
     * **已经切走**的那个指针（重启后被送回旧会话），SP 镜像与 DataStore 也可能就此互相不一致。
     *
     * 两条被否掉的替代：
     *  - `Mutex`：只保证互斥、**不保证顺序**（谁先抢到锁取决于线程池调度，竞态原样存在）；
     *  - `Dispatchers.IO.limitedParallelism(1)`：顺序性靠该调度器的**未文档化**实现细节，
     *    而本条要的恰恰是「顺序即正确性」，不该把正确性建在没写进契约的行为上。
     * 故用显式队列：调用侧**同步** `trySend`（不在协程里发 ⇒ 入队序恒等于调用序），
     * 单个消费者协程按 FIFO 串行执行 ⇒ 落盘序恒等于调用序，最后一次调用必然最后落盘。
     *
     * `UNLIMITED` + 永不 `close()` ⇒ `trySend` 恒成功、不丢意图；队列只在「一瞬多切」时短暂积压，
     * 每笔本身是毫秒级小写入。
     */
    private val writes = Channel<Persist>(Channel.UNLIMITED)

    private val _currentModelId = MutableStateFlow("")
    val currentModelId: StateFlow<String> = _currentModelId.asStateFlow()

    private val _currentAssistantId = MutableStateFlow("")
    val currentAssistantId: StateFlow<String> = _currentAssistantId.asStateFlow()

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    val selectedSessionId: StateFlow<String?> = _selectedSessionId.asStateFlow()

    // 首帧预填的会话指针（纠偏锚点）：权威校验失效时只撤销此值，不误伤期间用户的新选中
    private var primedSessionId: String? = null

    // 冷启动纠偏让位标志（2026-09-25 深链回跳）：启动后一旦发生**显式选中**（用户切助手/点会话，
    // 或通知点进来的深链回跳），[BootstrapService] 的权威回灌就整块让位——否则冷启动点通知会被
    // 随后跑完的 bootstrap 顶回盘上旧值（DataStore 首读是挂起读，深链由导航壳同步消费，几乎必然抢先）。
    // 置位点 = 一切外部选中入口（[selectAssistant] / [setSession] 的 persist=true 分支 /
    // [selectSessionInAssistant]）；构造期预填**不置位**——预填是待纠偏的猜测，不是用户意图。
    private var selectionTouched = false

    // —— 选中写盘的同值去重基准（2026-09-25）——
    // 基准 = 「最近一次**真正写盘成功**的值」，null = 从未写过（未知 ⇒ 首次必写）。
    // ⚠ 不可改用内存 StateFlow 当基准：revokePrimedSession 会把内存置 null 而**不写盘** ⇒
    //   拿内存当基准会「以为盘上也是 null」，永久漏写一次该失效 id；
    // ⚠ 也不可用 SP 镜像快照当基准：镜像**领先** DataStore，崩溃窗口内读到的镜像值可能从未落过权威源
    //   ⇒ 误跳过首次真实写。基准必须只由「写成功」这一事件推进。
    private var persistedModelId: String? = null
    private var persistedSessionId: String? = null

    // 按助手寄存「上次停留的会话」（内存态不落盘；空串 = 该助手停在懒播种新聊天态）。
    // 唯一写入点 = setSession（selectSession / clearSession / restoreSession 三路都收敛到它），
    // 唯一读取点 = selectAssistant（切回该助手时恢复）。会话删除/助手删除留下的僵尸记录
    // 由 selectAssistant 的归属校验兜住（校验不过即撤表），不另设清理时机。
    private val lastSessionByAssistant = mutableMapOf<String, String>()

    init {
        val snapshot = store.startupSnapshot()
        if (snapshot.modelId.isNotBlank()) _currentModelId.value = snapshot.modelId
        if (snapshot.assistantId.isNotBlank()) _currentAssistantId.value = snapshot.assistantId
        // 会话预填受 restoreLastSession 镜像门控（开关关 = 首帧就该是新聊天态，不预填）
        if (snapshot.restoreLastSession && snapshot.sessionId.isNotBlank()) {
            _selectedSessionId.value = snapshot.sessionId
            primedSessionId = snapshot.sessionId
        }
        // 落盘消费者：与预填无关，起在最后（首帧期间的选中照样入队，不会漏）
        scope.launch { consumeWrites() }
    }

    /**
     * 落盘消费者（唯一写者）：按 FIFO 串行执行意图。去重基准 [persistedModelId] / [persistedSessionId]
     * 只在这里推进，且只在**写成功后**推进。调用侧因此可能读到「已入队但尚未落盘」的旧基准 —— 该方向的
     * 误差只会多写一笔同值（无害），不会漏写；反过来才是错的，见基准字段的 KDoc。
     */
    private suspend fun consumeWrites() {
        for (cmd in writes) {
            try {
                applyWrite(cmd)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 单笔失败**不得终结消费循环**（原实现每笔独立 launch，一笔失败不会影响后来的笔；
                // 循环若死掉则此后所有落盘静默全丢），也不升级为崩溃（原实现会经 SupervisorJob
                // 打到默认异常处理器 = 崩）：该指针停在旧值，用户下次选中会重写。
                // 这是**有意的取舍**（脏数据 vs 崩溃，取脏数据），不是漏写错误处理。
            }
        }
    }

    /** 串行执行一笔落盘意图（唯一写者内部；分派表见 [Persist]）。 */
    private suspend fun applyWrite(cmd: Persist) {
        when (cmd) {
            is Persist.Model -> {
                store.setModelId(cmd.id)
                persistedModelId = cmd.id
            }
            is Persist.Session -> {
                store.setSessionId(cmd.id)
                persistedSessionId = cmd.id
            }
            is Persist.AssistantAndSession -> persistAssistantAndSession(cmd.assistantId, cmd.sessionId)
            is Persist.Assistant -> when {
                cmd.candidate.isBlank() -> persistAssistantAndSession(cmd.id, "")
                sessionRepo.getById(cmd.candidate)?.assistantId == cmd.id ->
                    persistAssistantAndSession(cmd.id, cmd.candidate)
                else -> {
                    lastSessionByAssistant.remove(cmd.id)
                    persistAssistantAndSession(cmd.id, "")
                    // 只撤「仍等于乐观值」的选中，不踩期间用户的新选中（手法同 revokePrimedSession）
                    if (_selectedSessionId.value == cmd.candidate) _selectedSessionId.value = null
                }
            }
        }
    }

    fun selectModel(id: String) {
        _currentModelId.value = id
        // 同值去重：重复选中同一模型不再入队（省下镜像 apply + DataStore edit 各一次）
        if (persistedModelId == id) return
        writes.trySend(Persist.Model(id))
    }

    /**
     * 切换助手（2026-09-22 语义变更：不再一律清空会话）。会话按助手归属，故**存旧取新**：
     * 离开前把当前会话寄存到旧助手名下，进入后恢复新助手上次停留的会话（无记录 = null 落懒播种，
     * 同旧行为）。持久 session_id 指针照写恢复值 ⇒ 冷启动「回到退出前会话」语义不变。
     * 恢复走「先上屏、后纠偏」：先乐观选中，再校验该会话仍存在且归属新助手（抽屉删除只清当前
     * 选中，清不掉本表里别的助手记录），失效则撤表 + 精确撤销。
     * ⚠ 不得退化成「保持原选中不清」：那会让 A 的会话在助手 B 下被**非法选中**（抽屉不高亮、
     * 标题栏错配，且 ensureSession 会把新消息挂进 A 的会话 = 跨助手串台）。
     *
     * 2026-09-25 性能整改：① 同助手重复点击**零查询零写盘**早退（现状 1 次 Room 查询 + 2 次写盘）；
     * ② 两键合并为**一次** [SelectionStore.setAssistantAndSession]（原「写助手键 → 查 Room → 写会话键」
     * 两次独立写 + 两次镜像提交，崩在中间留跨助手串台态）。
     * 2026-09-26：归属校验（Room 查询）与写盘一并移进落盘消费者 ⇒ 与其它写同序，见 [writes]。
     */
    fun selectAssistant(id: String) {
        val from = _currentAssistantId.value
        // 早退判据只需「新 id == 当前 id」：此分支下存旧取新写的就是当前选中、乐观值恒等于现状
        // ⇒ 不存在任何需要恢复的差量。而「切走再切回」（A→B→A）第二次 from=B≠id ⇒ 不落入早退，
        // 该做的会话恢复照做（只判 id 不会吞掉它）。
        if (id == from) return
        selectionTouched = true
        if (from.isNotBlank()) lastSessionByAssistant[from] = _selectedSessionId.value.orEmpty()
        _currentAssistantId.value = id
        val candidate = lastSessionByAssistant[id].orEmpty()
        _selectedSessionId.value = candidate.ifBlank { null }
        writes.trySend(Persist.Assistant(id, candidate))
    }

    /** 助手 + 会话一次写盘，写成功后推进会话指针的去重基准（助手指针无去重路径，故不设基准）。仅 [applyWrite] 调用。 */
    private suspend fun persistAssistantAndSession(assistantId: String, sessionId: String) {
        store.setAssistantAndSession(assistantId, sessionId)
        persistedSessionId = sessionId
    }

    fun selectSession(id: String) = setSession(id)

    /**
     * 深链专用（2026-09-25 通知回跳）：一次把助手 + 会话切到位，**助手键与会话键一笔写盘**。
     *
     * 为什么不是 [selectAssistant] + [selectSession] 两步：后者会在同一时刻发起**两笔异步写盘**
     * （`selectAssistant` 内部还要先查 Room 校验候选会话，再写候选值），深链目标值可能被那笔
     * 迟到的候选写盖回旧会话。本方法把「存旧、改助手、写目标会话」收敛成一次
     * [SelectionStore.setAssistantAndSession]，不存在第二笔写。
     *
     * 只做归属重绑，不做 [selectAssistant] 的候选会话恢复/失效撤销——目标会话由调用方（导航器）
     * 保证存在且归属该助手。
     */
    fun selectSessionInAssistant(assistantId: String, sessionId: String) {
        if (assistantId.isBlank() || sessionId.isBlank()) return
        val from = _currentAssistantId.value
        if (from != assistantId) {
            if (from.isNotBlank()) lastSessionByAssistant[from] = _selectedSessionId.value.orEmpty()
            _currentAssistantId.value = assistantId
        }
        selectionTouched = true
        lastSessionByAssistant[assistantId] = sessionId
        _selectedSessionId.value = sessionId
        // 同值去重（同 [setSession]）：助手与会话都没变才跳过；助手变了必须写——助手键也在这笔里
        if (from == assistantId && persistedSessionId == sessionId) return
        writes.trySend(Persist.AssistantAndSession(assistantId, sessionId))
    }

    /** 清空当前会话选中（删除会话 / 新建聊天后调用，让右侧回到懒播种空态；指针同清）。 */
    fun clearSession() = setSession(null)

    /**
     * 会话选中唯一写入口（[selectSession] / [clearSession] / [restoreSession] 共用）：
     * 内存指针 + 按助手寄存表 + 持久指针一次写齐；[persist]=false 供启动恢复用（指针本就
     * 从盘上读出，不回写）。寄存表只在此更新 ⇒ 今后新增会话写入点走这里就不会漏记。
     */
    private fun setSession(id: String?, persist: Boolean = true) {
        _selectedSessionId.value = id
        val assistant = _currentAssistantId.value
        if (assistant.isNotBlank()) lastSessionByAssistant[assistant] = id.orEmpty()
        if (!persist) return
        selectionTouched = true
        val value = id.orEmpty()
        // 同值去重：选中没变就不入队（切会话缓存占位 + 迟到覆盖会重复调到这里）
        if (persistedSessionId == value) return
        writes.trySend(Persist.Session(value))
    }

    /**
     * 启动恢复专用：只回灌内存助手 id，不清空会话选中、不回写 DataStore。
     * 与 [selectAssistant] 的区别：后者是用户切换动作（存旧取新 + 落盘），
     * 恢复期误用会把同批恢复的会话指针抹掉、且与恢复回写竞态。仅 BootstrapService 调用。
     * 启动后已有显式选中（含深链回跳）则整块让位（见 [selectionTouched]）。
     */
    fun restoreAssistant(id: String) {
        if (selectionTouched) return
        _currentAssistantId.value = id
    }

    /** 启动恢复专用：只回灌内存会话 id，不回写 DataStore（指针本就从盘上读出）；顺带寄存进按助手表。仅 BootstrapService 调用。 */
    fun restoreSession(id: String) {
        if (selectionTouched) return
        setSession(id, persist = false)
    }

    /**
     * 启动纠偏专用（纯内存）：权威校验判定预填指针失效（会话被删 / 归属不符 / 开关实为关）时
     * 撤销首帧预填值回 null，落懒播种虚拟新聊天态。
     * ⚠ 重点：只撤销「仍指向预填值」的选中——期间用户已切到新会话则不动（不踩用户操作），
     * 故不可用 [clearSession] 替代（其无条件清空 + 抹持久指针，会把用户新选中一并抹掉）。
     * 亦**不走 setSession**：撤销的是无效预填值，不该被寄存成「该助手上次会话」。
     * 仅 BootstrapService 调用。
     */
    fun revokePrimedSession() {
        val primed = primedSessionId ?: return
        if (_selectedSessionId.value == primed) _selectedSessionId.value = null
    }
}

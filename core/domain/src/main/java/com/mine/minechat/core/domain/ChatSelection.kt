package com.mine.minechat.core.domain

import com.mine.minechat.core.domain.repository.SelectionStore
import com.mine.minechat.core.domain.repository.SessionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
 * 基准见 [SelectionWriter.persistedModelId] 的 KDoc（必须是「最近一次真正写盘成功的值」）。
 * 不动 [restoreSession]（persist=false）/ [revokePrimedSession] / Bootstrap 直连 store 的路径 ——
 * 它们要么本就不写盘，要么权威语义与去重无关。
 * 另：深链回跳（通知点进来）与用户的显式选中会让会话指针的 bootstrap 纠偏让位，见 [selectionTouched]。
 *
 * ⚠ 落盘序（2026-09-26 性能债务 #13）：一切写盘走 [SelectionWriter] 单队列、单消费者**串行**执行，
 * 落盘序恒等于调用序（为什么不用 Mutex / limitedParallelism 见其 KDoc；2026-10-15 拆文件）。
 */
class ChatSelection(
    private val store: SelectionStore,
    private val sessionRepo: SessionRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _currentModelId = MutableStateFlow("")
    val currentModelId: StateFlow<String> = _currentModelId.asStateFlow()

    private val _currentAssistantId = MutableStateFlow("")
    val currentAssistantId: StateFlow<String> = _currentAssistantId.asStateFlow()

    private val _selectedSessionId = MutableStateFlow<String?>(null)
    val selectedSessionId: StateFlow<String?> = _selectedSessionId.asStateFlow()

    // 首帧预填的会话指针（纠偏锚点）：权威校验失效时只撤销此值，不误伤期间用户的新选中
    private var primedSessionId: String? = null

    // 冷启动纠偏让位标志（2026-09-25 深链回跳）：只服务 [restoreSession]——启动后一旦发生**显式选中**
    // （用户切会话/点会话/深链回跳），会话指针的权威回灌就让位，否则冷启动点通知会被随后跑完的
    // bootstrap 顶回盘上旧会话。置位点 = 一切外部选中入口（[selectSessionInAssistant] /
    // [setSession] 的 persist=true 分支）；构造期预填**不置位**——预填是待纠偏的猜测，不是用户意图。
    // ⚠ 助手指针**不走本标志**（2026-10-15 根治：selectionTouched 一刀切曾把「首启空指针灌兜底值」
    // 也挡掉 = 空助手卡死 + 发送静默吞消息，见 [restoreAssistant] 的三态判据）。
    private var selectionTouched = false

    // 助手预填猜测（2026-10-15）：构造期镜像预填的助手 id。预填≠用户意图 ⇒ 仍可被权威值纠偏；
    // 一经灌入/被用户显式选中取代即清空。会话指针不设同款字段——其空值既可能是「未恢复」也可能是
    // 「用户明确清空（新聊天）」，无法从值区分，只能靠 selectionTouched 标志。
    private var primedAssistantId: String? = null

    // —— 选中写盘的同值去重基准住在 [SelectionWriter]（写成功后推进；入队前读的取舍见其 KDoc）——

    // 按助手寄存「上次停留的会话」（内存态不落盘；空串 = 该助手停在懒播种新聊天态）。
    // 唯一写入点 = setSession（selectSession / clearSession / restoreSession 三路都收敛到它），
    // 唯一读取点 = selectAssistant（切回该助手时恢复）。会话删除/助手删除留下的僵尸记录
    // 由 selectAssistant 的归属校验兜住（校验不过即撤表），不另设清理时机。
    private val lastSessionByAssistant = mutableMapOf<String, String>()

    /**
     * 落盘写者（2026-10-15 自本类拆出 [SelectionWriter]——本文件撞单 .kt 300 行硬门，按铁律拆分；
     * 语义边界 = 「选中态（内存真值）」留本类、「落盘」归它）：单队列串行落盘、落盘序 = 调用序、
     * 同值去重基准，取舍全见其 KDoc。候选会话失效回调 = 撤寄存表 + 只撤「仍等于乐观值」的内存
     * 选中（不踩期间用户新选中，手法同 [revokePrimedSession]）。声明在 lastSessionByAssistant
     * 之后：回调虽运行期才执行，字段依赖按声明顺序读仍最直观。
     */
    private val writer = SelectionWriter(scope, store, sessionRepo) { assistantId, candidate ->
        lastSessionByAssistant.remove(assistantId)
        if (_selectedSessionId.value == candidate) _selectedSessionId.value = null
    }

    init {
        val snapshot = store.startupSnapshot()
        if (snapshot.modelId.isNotBlank()) _currentModelId.value = snapshot.modelId
        if (snapshot.assistantId.isNotBlank()) {
            _currentAssistantId.value = snapshot.assistantId
            primedAssistantId = snapshot.assistantId
        }
        // 会话预填受 restoreLastSession 镜像门控（开关关 = 首帧就该是新聊天态，不预填）
        if (snapshot.restoreLastSession && snapshot.sessionId.isNotBlank()) {
            _selectedSessionId.value = snapshot.sessionId
            primedSessionId = snapshot.sessionId
        }
        // 落盘消费者由 [SelectionWriter] 自起（其 init；构造期无任何入队可能，时机无差）
    }

    fun selectModel(id: String) {
        _currentModelId.value = id
        // 同值去重：重复选中同一模型不再入队（省下镜像 apply + DataStore edit 各一次）
        if (writer.persistedModelId == id) return
        writer.enqueue(SelectionWriter.Persist.Model(id))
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
     * 2026-09-26：归属校验（Room 查询）与写盘一并移进落盘消费者 ⇒ 与其它写同序，见 [SelectionWriter]。
     */
    fun selectAssistant(id: String) {
        val from = _currentAssistantId.value
        // 早退判据只需「新 id == 当前 id」：此分支下存旧取新写的就是当前选中、乐观值恒等于现状
        // ⇒ 不存在任何需要恢复的差量。而「切走再切回」（A→B→A）第二次 from=B≠id ⇒ 不落入早退，
        // 该做的会话恢复照做（只判 id 不会吞掉它）。
        if (id == from) return
        selectionTouched = true
        primedAssistantId = null // 用户显式切换 = 意图取代预填猜测（见 restoreAssistant 判据②）
        if (from.isNotBlank()) lastSessionByAssistant[from] = _selectedSessionId.value.orEmpty()
        _currentAssistantId.value = id
        val candidate = lastSessionByAssistant[id].orEmpty()
        _selectedSessionId.value = candidate.ifBlank { null }
        writer.enqueue(SelectionWriter.Persist.Assistant(id, candidate))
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
            primedAssistantId = null // 深链确定意图 = 取代预填猜测（见 restoreAssistant 判据③）
        }
        selectionTouched = true
        lastSessionByAssistant[assistantId] = sessionId
        _selectedSessionId.value = sessionId
        // 同值去重（同 [setSession]）：助手与会话都没变才跳过；助手变了必须写——助手键也在这笔里
        if (from == assistantId && writer.persistedSessionId == sessionId) return
        writer.enqueue(SelectionWriter.Persist.AssistantAndSession(assistantId, sessionId))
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
        if (writer.persistedSessionId == value) return
        writer.enqueue(SelectionWriter.Persist.Session(value))
    }

    /**
     * 启动灌入（仅 BootstrapService 调用）：把盘上权威值或首启兜底值灌进内存助手指针。
     *
     * **让位三态判据（2026-10-15 根治）**：
     *  ① 内存为空 → **必灌**。首启从未选过助手（镜像/DataStore 均空）时，用户先碰了会话级操作
     *    （点「新聊天」等）也不能挡灌入——旧判据用 [selectionTouched] 一刀切「碰过任何选中就全让」，
     *    把这条也挡掉 ⇒ 空助手卡死整进程（侧边栏兜底头像、发送静默吞消息），是本次根治的病灶。
     *  ② 内存仍等于构造期预填猜测 → 可灌。预填≠用户意图（ChatSelection KDoc 原口径），权威值
     *    允许纠偏（含镜像漂移修正：镜像旧值 ≠ DataStore 权威值时以灌入值为准）。
     *  ③ 内存为其他非空值 = 用户显式选中 / 深链已确定的意图 → 不覆盖（深链保护语义，承自旧守卫）。
     *
     * 与 [selectAssistant] 的区别照旧：后者是用户切换动作（存旧取新 + 落盘），恢复期误用会把
     * 同批恢复的会话指针抹掉、且与恢复回写竞态。不清空会话选中、不回写 DataStore。
     */
    fun restoreAssistant(id: String) {
        val current = _currentAssistantId.value
        if (current.isNotBlank() && current != primedAssistantId) return
        _currentAssistantId.value = id
        primedAssistantId = null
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

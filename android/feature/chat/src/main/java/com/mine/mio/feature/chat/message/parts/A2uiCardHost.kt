package com.mine.mio.feature.chat.message.parts

import android.content.Context
import androidx.a2ui.compose.ui.A2uiMessageProcessor
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.a2ui.model.catalog.functions.A2uiLocaleProvider
import androidx.a2ui.model.processor.A2uiActionInterceptor
import androidx.a2ui.model.processor.A2uiMessageProcessor
import androidx.a2ui.model.protocol.A2uiCreateSurfaceMessage
import androidx.a2ui.model.protocol.A2uiDeleteSurfaceMessage
import androidx.a2ui.model.protocol.A2uiEventAction
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.a2ui.catalog.A2uiAudioPlayerRenderer
import androidx.compose.material3.a2ui.catalog.A2uiImageRenderer
import androidx.compose.material3.a2ui.catalog.A2uiVideoRenderer
import androidx.compose.material3.a2ui.catalog.MaterialA2uiBasicCatalogV1Defaults
import androidx.compose.material3.a2ui.catalog.materialA2uiBasicCatalogV1
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import com.mine.mio.feature.chat.A2uiActionBus
import com.mine.mio.feature.chat.A2uiActionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

// A2UI 消息级渲染宿主（M2，方案档案 D9）：一条消息共享一个 processor——跨块同 surface 编排的根基
// （后块 updateComponents/updateDataModel/deleteSurface 能摸到前块建的面）。
// 生命周期（M2.1 修复）：住 [A2uiCardHostRegistry] 进程级寄存表（LRU）——**出屏不销毁、回屏原样复用**：
// 数据模型状态（TextField/勾选/拖动等双向绑定值）不回炉 + 回屏首帧即全高（feed 早已完成，零增长零弹跳）；
// regenerate = 单轨清空下文并新建 messageId ⇒ 新宿主自然重建；插话段重启（steer 清 parts 重长）= 同 messageId 新内容
// ⇒ [resetForRestart] 删旧面清账本从零重喂。
internal class A2uiCardHost(context: Context, bus: A2uiActionBus) {
    private val preparations = java.util.concurrent.ConcurrentHashMap<Int, A2uiPreparation>()
    fun preparation(ordinal: Int): A2uiPreparation = preparations.computeIfAbsent(ordinal) { A2uiPreparation() }

    val processor: A2uiMessageProcessor = A2uiMessageProcessor(
        catalogs = listOf(basicCatalog(context)),
        interceptors = listOf(
            // 官方拦截点（M2 方案 D7 收口）：按钮点击现场 → 总线（action 原样放行，outboundEvents 无人收听）
            A2uiActionInterceptor { action ->
                if (action is A2uiEventAction) {
                    bus.post(
                        A2uiActionEvent(
                            eventName = action.eventName,
                            context = action.context,
                            surfaceId = action.surfaceId,
                            componentId = action.componentId,
                        ),
                    )
                }
                action
            },
        ),
    )

    // ⚠ 账本键 = **A2ui 分片序号**（消息内第几张卡），不是绝对 partIndex（M2.5 修复）：
    // partIndex 在「流式态」与「落库回读态」之间会漂移——落库收尾 finalParts 丢弃空白 Text 分片，
    // 其后所有分片下标前移；宿主进程级常驻（回 home / 按返回退出再进，进程未死），旧下标的账本
    // 与新下标的查询对不上 ⇒ 从零重投 ⇒ 对已存在 surfaceId 重复 createSurface 被拒 ⇒ 卡降级。
    // A2ui 分片序号不受空白 Text 增删影响，是跨两种形态稳定的身份。

    // 卡序号 → 已投喂信封数（增量投喂游标——createSurface 重复投喂会被拒，只喂新到者）
    val fed = mutableStateMapOf<Int, Int>()

    // 卡序号 → 已投喂信封串快照（段重启检测：新内容不以旧前缀开头 = steer 重吐，整账本重置）
    val fedEnvelopes = mutableStateMapOf<Int, List<String>>()

    // 卡序号 → 拒收降级标记（元素级隔离：一个块烂不影响别的块）
    val rejected = mutableStateMapOf<Int, Boolean>()

    // surfaceId → 建面所在的卡序号 ordinal（跨流式/换肤/落库回读恒定不变，预热与首帧零漂移直接命中）。
    val owner = mutableStateMapOf<String, Int>()

    // 段重启纪元：重置后 +1——各卡投喂 LaunchedEffect 挂此键，账本清零后全体重喂
    val restartEpoch = mutableIntStateOf(0)

    // 收集循环宿主 scope（M2.7 修复，真机探针实锤 + 官方源码定罪）：官方契约 = collectMessages
    // 必须住在「宿主生命周期」scope（文档点名 ViewModel 级）——**绝不能挂组合域**（LaunchedEffect）：
    // 收集循环退出时官方 finally 会 surfaceGroup.clear() 清空全部面（dispose 契约，防泄漏），
    // 回 home → activity 销毁取消收集 → 面全清 → 回屏后账本在面没了 = 卡消失。
    // 宿主住进程级寄存表 = 消息级生命周期，创建即启动收集，LRU 淘汰时 [dispose] 取消 → 官方清面释放。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch { processor.collectMessages() }
    }

    /** 淘汰释放（寄存表 LRU 逐出时调）：取消收集循环 → 官方 finally 清面；宿主随 GC 走 */
    fun dispose() {
        scope.cancel()
    }

    /** 幂等增量投喂信封（进屏前预热与组合期共用）；返回本次新建立的 surfaceId 集合供预热器等待就绪。 */
    fun feed(ordinal: Int, prepared: PreparedA2ui): Set<String> {
        val envelopes = prepared.result.envelopes
        var fedCount = fed[ordinal] ?: 0
        val previous = fedEnvelopes[ordinal]
        if (fedCount > 0 && (envelopes.size < fedCount || previous == null || envelopes.take(fedCount) != previous)) {
            resetForRestart()
            fedCount = 0
        }
        val created = LinkedHashSet<String>()
        while (fedCount < envelopes.size) {
            val message = prepared.messages[fedCount]
            when (message) {
                is A2uiCreateSurfaceMessage -> {
                    owner[message.surfaceId] = ordinal
                    created += message.surfaceId
                }
                is A2uiDeleteSurfaceMessage -> {
                    owner.remove(message.surfaceId)
                    created.remove(message.surfaceId)
                }
                else -> Unit
            }
            val ok = message != null && runCatching { processor.processMessage(message) }.isSuccess
            fedCount++
            fed[ordinal] = fedCount
            fedEnvelopes[ordinal] = envelopes.take(fedCount)
            if (!ok) {
                rejected[ordinal] = true
                break
            }
        }
        return created
    }

    /** 检查某张卡的当前源码是否已完成解析与投喂（含降级拒收态，防反复预热）。 */
    fun isReady(ordinal: Int, raw: String): Boolean {
        val prepared = preparation(ordinal).peek(raw) ?: return false
        if (rejected[ordinal] == true) return true
        val envelopes = prepared.result.envelopes
        if (envelopes.isEmpty()) return true
        return (fed[ordinal] ?: 0) >= envelopes.size
    }

    /** 段重启（插话 steer 后同消息重吐卡）：删本宿主全部面 + 清账本；各卡经 restartEpoch 重新从零投喂 */
    fun resetForRestart() {
        owner.keys.toList().forEach { surfaceId ->
            runCatching { processor.processMessage(A2uiDeleteSurfaceMessage(surfaceId)) }
        }
        owner.clear()
        fed.clear()
        fedEnvelopes.clear()
        rejected.clear()
        restartEpoch.intValue++
    }
}

// A2UI 宿主寄存表（M2.1 修复：宿主出组合域）：messageId → host，访问序 LRU 上限 [limit]——
// 出屏不销毁（状态/首帧全高两修的根基）；被淘汰的宿主回屏重建 = 回到模型原值（同修复前行为，可接受降级）。
// 淘汰即释放（M2.7）：逐出前 [A2uiCardHost.dispose] 取消收集循环 → 官方 finally 清面防泄漏。
// 删消息/换会话不挂清理口：LRU 自然淘汰，免三处穿层接线（零冗余防线——一道守卫设在一个位置）。
// 仅主线程访问（组合域唯一写读方），不加同步。
internal class A2uiCardHostRegistry(private val limit: Int = 32) {
    private val hosts = object : LinkedHashMap<String, A2uiCardHost>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, A2uiCardHost>?): Boolean {
            val evict = size > limit
            if (evict) eldest?.value?.dispose()
            return evict
        }
    }

    fun peek(messageId: String): A2uiCardHost? = hosts[messageId]

    fun hostOf(messageId: String, create: () -> A2uiCardHost): A2uiCardHost = hosts.getOrPut(messageId, create)

    fun clear() {
        hosts.values.forEach { it.dispose() }
        hosts.clear()
    }
}

// 媒体三渲染器空桩（图/视/音走 Coil/Media3 = 远期；openUrl 默认 Functions(context) 已真开 Intent）
// + tabs 换自研实现（2026-11-14）：官方 Tab 标题带 = 固定 TabRow 等分宽 + 单行 Ellipsis，
//   窄卡里 5 个 tab 标题全被砍成「…」；换成 PrimaryScrollableTabRow = 自然宽 + 超宽横滑。
//   详见 A2uiTabs.kt（唯一自研 catalog 组件；官方改可滚动即整删撤这一行）。
private fun basicCatalog(context: Context) = materialA2uiBasicCatalogV1(
    image = MaterialA2uiBasicCatalogV1Defaults.image(
        A2uiImageRenderer { _, _, _, modifier, _ -> Box(modifier) },
    ),
    video = MaterialA2uiBasicCatalogV1Defaults.video(
        A2uiVideoRenderer { _, modifier, _ -> Box(modifier) },
    ),
    audioPlayer = MaterialA2uiBasicCatalogV1Defaults.audioPlayer(
        A2uiAudioPlayerRenderer { _, _, modifier, _ -> Box(modifier) },
    ),
    card = MioA2uiCard,
    tabs = MioA2uiTabs,
    modal = MioA2uiModal,
    divider = MioA2uiDivider,
    button = MioA2uiButton,
    column = MioA2uiColumn,
    // 卡内输入框派发公共 EditorTextField（单行/多行同一件），详见 A2uiTextField.kt
    textField = MioA2uiTextField,
    checkBox = MioA2uiCheckBox,
    choicePicker = MioA2uiChoicePicker,
    slider = MioA2uiSlider,
    functions = A2uiBasicCatalogV1.Functions(
        context,
        localeProvider = A2uiLocaleProvider { Locale.getDefault() },
    ),
)

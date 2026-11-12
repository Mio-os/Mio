package com.mine.minechat.feature.chat.message.parts

import android.content.Context
import androidx.a2ui.compose.ui.A2uiMessageProcessor
import androidx.a2ui.compose.ui.catalog.A2uiBasicCatalogV1
import androidx.a2ui.model.catalog.functions.A2uiLocaleProvider
import androidx.a2ui.model.processor.A2uiActionInterceptor
import androidx.a2ui.model.processor.A2uiMessageProcessor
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
import com.mine.minechat.feature.chat.A2uiActionBus
import com.mine.minechat.feature.chat.A2uiActionEvent
import java.util.Locale

// A2UI 消息级渲染宿主（M2，方案档案 D9）：一条消息共享一个 processor——跨块同 surface 编排的根基
// （后块 updateComponents/updateDataModel/deleteSurface 能摸到前块建的面）。
// 生命周期（M2.1 修复）：住 [A2uiCardHostRegistry] 进程级寄存表（LRU）——**出屏不销毁、回屏原样复用**：
// 数据模型状态（TextField/勾选/拖动等双向绑定值）不回炉 + 回屏首帧即全高（feed 早已完成，零增长零弹跳）；
// regenerate = 新版本行新 messageId ⇒ 新宿主自然重建；插话段重启（steer 清 parts 重长）= 同 messageId 新内容
// ⇒ [resetForRestart] 删旧面清账本从零重喂。
internal class A2uiCardHost(context: Context, bus: A2uiActionBus) {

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

    // surfaceId → 建面所在的 partIndex（渲染归属：各卡只画自己块里建的面；deleteSurface 时摘除）。
    // 值仍是绝对 partIndex（渲染过滤要用当前下标），由各卡每次组合幂等重登记——下标漂移也能自愈。
    val owner = mutableStateMapOf<String, Int>()

    // 段重启纪元：重置后 +1——各卡投喂 LaunchedEffect 挂此键，账本清零后全体重喂
    val restartEpoch = mutableIntStateOf(0)

    // collectMessages 单点闸：宿主常驻后，回屏的 LaunchedEffect 会再次触发收集——
    // 重复收集同一 processor 的内部队列属未定义行为，此闸保证全进程至多一个在飞收集协程
    //（出屏取消时 finally 复位，回屏重启；activeSurfaces 是 StateFlow，无收集者也保得住已算好的面）。
    private var collecting = false

    /** 单点收集：已在收集则直接返回（宿主常驻跨多段组合域的唯一入口） */
    suspend fun collectOnce() {
        if (collecting) return
        collecting = true
        try {
            processor.collectMessages()
        } finally {
            collecting = false
        }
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
    }}

// A2UI 宿主寄存表（M2.1 修复：宿主出组合域）：messageId → host，访问序 LRU 上限 [limit]——
// 出屏不销毁（状态/首帧全高两修的根基）；被淘汰的宿主回屏重建 = 回到模型原值（同修复前行为，可接受降级）。
// 删消息/换会话不挂清理口：LRU 自然淘汰，免三处穿层接线（零冗余防线——一道守卫设在一个位置）。
// 仅主线程访问（组合域唯一写读方），不加同步。
internal class A2uiCardHostRegistry(private val limit: Int = 32) {
    private val hosts = object : LinkedHashMap<String, A2uiCardHost>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, A2uiCardHost>?): Boolean = size > limit
    }

    fun hostOf(messageId: String, create: () -> A2uiCardHost): A2uiCardHost = hosts.getOrPut(messageId, create)
}

// 媒体三渲染器空桩（图/视/音走 Coil/Media3 = 远期；openUrl 默认 Functions(context) 已真开 Intent）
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
    functions = A2uiBasicCatalogV1.Functions(
        context,
        localeProvider = A2uiLocaleProvider { Locale.getDefault() },
    ),
)

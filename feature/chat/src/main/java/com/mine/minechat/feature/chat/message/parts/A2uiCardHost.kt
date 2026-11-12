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
// 生命周期：BubbleParts 按 messageId remember——regenerate = 新版本行新 messageId ⇒ 新宿主自然重建；
// 插话段重启（steer 清 parts 重长）= 同 messageId 新内容 ⇒ [resetForRestart] 删旧面清账本从零重喂。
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

    // partIndex → 已投喂信封数（增量投喂游标——createSurface 重复投喂会被拒，只喂新到者）
    val fed = mutableStateMapOf<Int, Int>()

    // partIndex → 已投喂信封串快照（段重启检测：新内容不以旧前缀开头 = steer 重吐，整账本重置）
    val fedEnvelopes = mutableStateMapOf<Int, List<String>>()

    // partIndex → 拒收降级标记（元素级隔离：一个块烂不影响别的块）
    val rejected = mutableStateMapOf<Int, Boolean>()

    // surfaceId → 建面所在的 partIndex（渲染归属：各卡只画自己块里建的面；deleteSurface 时摘除）
    val owner = mutableStateMapOf<String, Int>()

    // 段重启纪元：重置后 +1——各卡投喂 LaunchedEffect 挂此键，账本清零后全体重喂
    val restartEpoch = mutableIntStateOf(0)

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

package com.mine.minechat.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue

/**
 * 列表交互上报通道（2026-11-05 重构后仅剩两个职责）：
 *
 * 1. [followEpoch]：外层**显式**滚动（FAB 回底 / 发送 / 会话定位）的世代计数——内层思考预览
 *    （[com.mine.minechat.feature.chat.message.parts.ReasoningPreviewTailPin]）观察它，
 *    外层显式回底时内层也恢复跟尾（外→内唯一通道）。
 * 2. 读位上报（[beginReading]/[endReading]）：用户展开了某个内容卡 → 计入 [ReadingState]。
 *    2026-11-05 起读位**不再参与任何滚动判定**（跟随改为无状态几何 isAtBottom，展开把底边
 *    推出带宽天然不钉底），唯一消费者 = 完成折盒延后（D2：生成结束那拍还在读 ⇒ 推迟折盒）。
 *
 * 历史上的 collapseIntent / reportBubbleHeight / heightLanded 已随指令机器退役
 * （收缩保底、异步高度补钉都不存在了——布局变化统一由自动跟随效应的 isAtBottom 钉底覆盖）。
 */
internal class ListAnchor(
    private val onFollowEpoch: () -> Int = { 0 },
    private val onReadingStart: (Any) -> Unit = {},
    private val onReadingEnd: (Any) -> Unit = {},
    private val onIsReading: () -> Boolean = { false },
) {

    /** 外层显式滚动世代（内层预览恢复跟尾的信号源）。 */
    fun followEpoch(): Int = onFollowEpoch()

    /** 是否有人正在读（完成折盒据此延后）。 */
    fun isReading(): Boolean = onIsReading()

    /**
     * 开始读位：返回组件必须原样保存的 token（不要重新 new）。
     * 未接线（弹窗/Preview）时 [LocalListAnchor] 为 null，调用方不会走到这里。
     */
    fun beginReading(): Any {
        val token = Any()
        onReadingStart(token)
        return token
    }

    /** 结束读位：幂等；token 未登记（会话重定位已清空）时无副作用。 */
    fun endReading(token: Any) {
        onReadingEnd(token)
    }
}

/** 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内）⇒ 消费方自动空转、零副作用。 */
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }

/**
 * 读位 → token 的绑定：`active` 变 true 时 begin、变 false 时 end；组件销毁时兜底 end。
 * 让「用户在读这里」成为自动成对的电平，避免每个展开面各写一套。
 *
 * ⚠ 首次组合即 `active=true` 的场景（如 `<details open>`、恢复的展开态）必须由调用方与
 * 「用户真的点过/划走过」相与，否则会把默认态误当成读位。
 */
@Composable
internal fun rememberReadingToken(active: Boolean, listAnchor: ListAnchor?): Any? {
    var token by remember(listAnchor) { mutableStateOf<Any?>(null) }
    val currentToken by rememberUpdatedState(token)
    DisposableEffect(listAnchor) {
        onDispose {
            val stale = currentToken
            if (stale != null) listAnchor?.endReading(stale)
        }
    }
    LaunchedEffect(active, listAnchor) {
        if (active && token == null) {
            token = listAnchor?.beginReading()
        } else if (!active && token != null) {
            listAnchor?.endReading(token!!)
            token = null
        }
    }
    DisposableEffect(listAnchor, token) {
        onDispose { token?.let { listAnchor?.endReading(it) } }
    }
    return token
}

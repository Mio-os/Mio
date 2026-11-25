package com.mine.mio.feature.chat.message

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

// 列表交互上报通道：显式阅读、保持展开与手动展开测量各有一个入口。
// 读位上报（beginReading/endReading）：用户展开内容卡时计入 ReadingState，供完成折盒延后消费。
internal class ListAnchor(
    private val onReadingStart: (Any, Boolean) -> Unit = { _, _ -> },
    private val onReadingEnd: (Any) -> Unit = {},
    private val onIsReading: () -> Boolean = { false },
    private val onExpansionStart: () -> ExpansionHandle? = { null },
) {

    fun beginExpansion(): ExpansionHandle? = onExpansionStart()

    // 是否有人正在读（完成折盒据此延后）。
    fun isReading(): Boolean = onIsReading()

    // 开始读位：返回组件必须原样保存的 token（不要重新 new）。
    fun beginReading(detachFollow: Boolean): Any {
        val token = Any()
        onReadingStart(token, detachFollow)
        return token
    }

    // 结束读位：幂等；token 未登记时无副作用。
    fun endReading(token: Any) {
        onReadingEnd(token)
    }
}

internal interface ExpansionHandle {
    fun onMeasured(deltaPx: Float)
    fun finish()
    fun cancel()
}

// 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内），消费方自动空转。
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }

// 读位 → token 绑定：active 变 true 时 begin、变 false 时 end，销毁时兜底 end。
// 首次组合即 active=true 的场景须由调用方与「用户真的点过」相与，避免误判默认态为读位。
@Composable
internal fun rememberReadingToken(active: Boolean, listAnchor: ListAnchor?, detachFollow: Boolean = true): Any? {
    var token by remember(listAnchor) { mutableStateOf<Any?>(null) }
    DisposableEffect(active, listAnchor, detachFollow) {
        val current = if (active) listAnchor?.beginReading(detachFollow) else null
        token = current
        onDispose {
            if (current != null) {
                listAnchor?.endReading(current)
                if (token === current) token = null
            }
        }
    }
    return token
}

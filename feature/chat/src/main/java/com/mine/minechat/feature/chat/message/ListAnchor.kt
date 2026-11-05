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
 * 列表交互上报通道（internal，feature 内闭环）：上游组件「报意图/报实测」，滚动执行权独家归
 * [ScrollDirector]（单写者铁律）——组件永不直接碰滚动条。
 *
 * 2026-11-04 二十一拍：读位从「1.5s 定时器」改为**电平**。组件展开/内层被划走时 [beginReading]
 * 拿 token，收起/回尾/销毁时 [endReading]；Director 把 token 放进 [FollowState.readingTokens]。
 * 非空期间观察器①②停火、意图④不发、Pin/Settle/Trim 执行丢弃——读多久都不会被下一 chunk 拽回。
 * 组合层用 [rememberReadingToken] 把「电平 → token」的成对关系自动兜住（含销毁），别手写。
 *
 * 另两条围绕「顶边一格不许动」（2026-10-29 用户裁定）：
 * - [collapseIntent]：思考框**自动闭合** → [CollapseSlack.arm]，末尾垫高补掉变矮差额；
 * - [reportBubbleHeight]：末条气泡实测高 → 垫高器逐帧跟随。
 */
internal class ListAnchor(
    private val onReadingStart: (Any) -> Unit = {},
    private val onReadingEnd: (Any) -> Unit = {},
    private val onCollapse: (Float) -> Unit = {},
    private val onBubbleHeight: (Float) -> Unit = {},
    private val onFollowEpoch: () -> Int = { 0 },
    private val onIsReading: () -> Boolean = { false },
    private val onHeightLanded: () -> Unit = {},
) {

    /** 外层「用户要求回底/重定位」世代：内层预览观察它，恢复跟尾（外→内唯一通道）。 */
    fun followEpoch(): Int = onFollowEpoch()

    /** 是否有人正在读（完成折盒据此延后：读位优先，读完再折）。 */
    fun isReading(): Boolean = onIsReading()

    /**
     * 异步高度真正落地（图片解码完成等）——生成期/非生成期都请求一次贴底；
     * 执行侧过 blocked 闸（脱离/触摸/滚动/读位一律丢弃），不是逐帧反馈环。
     */
    fun heightLanded() = onHeightLanded()

    /**
     * 开始读位：返回组件必须原样保存的 token（不要重新 new）。
     * 未接线（弹窗/Preview）时 [LocalListAnchor] 为 null，调用方不会走到这里。
     */
    fun beginReading(): Any {
        val token = Any()
        onReadingStart(token)
        return token
    }

    /** 结束读位：幂等；token 未登记（会话重定位/回底已清空）时无副作用。 */
    fun endReading(token: Any) {
        onReadingEnd(token)
    }

    /**
     * 自动收紧意图：思考框**自动闭合**那拍（`Preview` → `Collapsed`，非用户点开）上报。
     * 列表层据此把末条气泡的收缩差额补成高度下限——总高不变 ⇒ LazyList 无 clamp ⇒
     * 框顶与上文历史零位移，闭合视觉只由框内顶锚完成（卡顶钉死、底边向上收）。
     *
     * [selfHeightPx] = 发起闭合那一步**自身**的内容高（即将消失的那段）。列表层用它给下限
     * 加帽子（最多只能比内容高这么多），拦掉「用户手动收起整条展开链时，旧下限把气泡撑空」
     * 那类超出本次闭合的增高；0/未测 = 帽子不生效（旧口径）。
     */
    fun collapseIntent(selfHeightPx: Float = 0f) {
        onCollapse(selfHeightPx)
    }

    /** 末条气泡实测高度（px）上报：垫高器据此把差额补回，正文长回原高时自然退场。 */
    fun reportBubbleHeight(px: Float) {
        onBubbleHeight(px)
    }
}

/** 列表层 provide 一份；未包裹时为 null（@Preview / 弹层内）⇒ 消费方自动空转、零副作用。 */
internal val LocalListAnchor: ProvidableCompositionLocal<ListAnchor?> = compositionLocalOf { null }

/**
 * 读位电平 → token 的绑定：`active` 变 true 时 begin、变 false 时 end；组件销毁时兜底 end。
 * 让「用户在读这里」成为自动成对的电平，避免每个展开面各写一套。
 *
 * `active` 的两个来源：① 用户点开（展开态）；② 内层预览被划走（脱离态）。
 * ⚠ 首次组合即 `active=true` 的场景（如 `<details open>`、autoCollapse=false 的思考链、
 * 进程重启后被 rememberSaveable 恢复的展开态）必须由调用方与「用户真的点过/划走过」相与，
 * 否则会把默认态误当成读位，把整轮流式跟随无声停掉。
 */
@Composable
internal fun rememberReadingToken(active: Boolean, listAnchor: ListAnchor?): Any? {
    var token by remember(listAnchor) { mutableStateOf<Any?>(null) }
    val currentToken by rememberUpdatedState(token)
    // anchor 身份变化时先把旧 token 结掉（批 5：remember(listAnchor) 会丢弃旧值，
    // 不显式 end 会留一个永远不清的读位，follow 被无声停掉）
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

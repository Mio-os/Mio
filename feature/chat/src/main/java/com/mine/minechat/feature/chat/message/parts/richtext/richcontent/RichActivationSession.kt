package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.runtime.withFrameNanos
import com.mine.minechat.core.model.log.MineLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 激活层会话控制器（2026-10-11 自 [RichContentHost] 拆出守 300 硬门；行为零变）：
 * 视图 acquire（只换父不销毁 D5）/ 布局落定后装载 / 刷新重截标记 / 手势返回 / 退出结算。
 *
 * **刷新重截语义**：首帧是独立缓存产物（键含源码哈希——时钟页时间是运行时 JS 状态、不进哈希 ⇒
 * reload 永不更新首帧）；且渲染管线与激活层共享同一实例、层内同步重截会被管线抢视图顶掉活页。
 * 故刷新 = 标记待重截 + reload 活页；退出 [clear] 时 [drain] = 先删旧帧再强制重渲染，卡片首帧
 * 更新为退出那一刻（首帧只在列表被看见，效果落点 = 退出后）。
 *
 * **定格语义**（快照一屏化与手动定格 D2）：[freeze] = 抓活页当前 DOM（[RichFreezeCapture] 克隆
 * 序列化 + 剥 script）暂存；收层 [drain] 走 [RichContentCoordinator.capture]（同键覆盖，不删旧帧
 * ——覆盖写本身即防垃圾）。定格与刷新同块并存时**定格胜出**（更新的用户意图）。
 */
internal class RichActivationSession(
    private val scope: CoroutineScope,
    private val view: () -> WebView,
    private val resetView: () -> Unit,
    private val hasView: () -> Boolean,
    private val store: RichContentSnapshotStore,
    private val coordinator: RichContentCoordinator,
    private val load: suspend (RichActivation) -> Unit,
) {

    /** 当前激活会话 spec（刷新重截要键五元组；收层清空）。 */
    var activationSpec: RichRenderSpec? = null

    private val pendingRecapture = mutableListOf<RichRenderSpec>()

    /** 待定格条目（D2）：抓取的 DOM 暂存到收层结算（blockId 去重，后到顶先到）。 */
    private val pendingFreeze = mutableListOf<Pair<RichRenderSpec, String>>()

    // —— 首帧隔离活态机（2026-10-11 GPT 裁决 A 案四边界）：gen 代次令牌验身一切迟到回调；
    // 撤罩唯一条件 = 本次代次 postVisualStateCallback 就绪（onPageFinished ≠ 首帧就绪）；
    // 失败/超时 = 保罩转 Failed + 重试出口，绝不裸奔露驻留旧页。
    private val _liveState = MutableStateFlow<RichActivationLiveState>(RichActivationLiveState.Masked)
    val liveState: StateFlow<RichActivationLiveState> = _liveState
    private var gen = 0L
    private var loadArmedGen = -1L // 装载已发出的代次（装载前的迟到 pageFinished 不配撤罩）
    private var liveWaitJob: Job? = null

    /** 新激活开始：代次 +1 + 罩复位（遮罩由层同帧前置，见 RichContentActivationLayer）。 */
    fun begin(spec: RichRenderSpec): Long {
        gen++
        loadArmedGen = -1L
        liveWaitJob?.cancel()
        _liveState.value = RichActivationLiveState.Masked
        activationSpec = spec
        return gen
    }

    /** 装载已发出（loadUrl/loadDataWithBaseURL 之后）：此后本次代次的 pageFinished 才配 arm 就绪链。 */
    fun markLoadStarted(loadedGen: Long) {
        if (loadedGen == gen) loadArmedGen = loadedGen
    }

    /** 面板/壳页 commit（onPageFinished 路由）：验代次 + 验装载已发 ⇒ 挂视觉就绪回调 + 超时保罩job。 */
    fun notePageCommitted(view: WebView, url: String) {
        if (gen != loadArmedGen || _liveState.value is RichActivationLiveState.Live) return
        val g = gen
        view.postVisualStateCallback(
            g,
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    // onComplete = 提交时的视觉状态已绘制（平台契约）；验代次防旧激活迟到撤新罩
                    if (requestId == g && g == gen) _liveState.value = RichActivationLiveState.Live
                }
            },
        )
        liveWaitJob?.cancel()
        liveWaitJob = scope.launch {
            delay(ACTIVATION_LIVE_TIMEOUT_MS)
            if (g == gen && _liveState.value is RichActivationLiveState.Masked) {
                _liveState.value = RichActivationLiveState.Failed("timeout")
            }
        }
        MineLog.w(TAG_SESSION, "激活罩: arm gen=$g url=${url.take(40)}") // TODO(debug) 结案后移除
    }

    /** 主帧装载错误：本次代次且仍在罩内 ⇒ 保罩转 Failed（重试 = reload 重走就绪链）。 */
    fun noteLoadFailed(reason: String) {
        if (_liveState.value is RichActivationLiveState.Masked) {
            _liveState.value = RichActivationLiveState.Failed(reason)
        }
    }

    /** 重试：罩复位 + reload（pageFinished 再路由 ⇒ 重 arm 就绪链；代次不变 = 同一激活）。 */
    fun retryLive(view: () -> WebView) {
        if (_liveState.value !is RichActivationLiveState.Failed) return
        _liveState.value = RichActivationLiveState.Masked
        view().reload()
    }

    /** 收层：代次作废（迟到回调全弃）+ 超时job 撤 + 罩复位。 */
    fun endActivation() {
        gen++
        loadArmedGen = -1L
        liveWaitJob?.cancel()
        _liveState.value = RichActivationLiveState.Masked
    }

    /**
     * 激活层 AndroidView 工厂（主线程）：**只换父不装载**——装载时机决定页面初始视口（见宿主 KDoc）。
     *
     * **限域 B（2026-10-11 GPT 裁决 + 用户观感终审）**：实例在席即视同驻留文档 ⇒ 销毁换新。
     * 过近似安全：空白实例（创建-装载毫秒竞态）最多多付一次可接受白起；欠近似 = 旧文档残留闪，
     * 不可接受。新实例首帧纯白 ⇒ 残留物理不可能，快照遮罩上屏逻辑随之退役（就绪/失败保护保留）。
     */
    fun acquire(): WebView {
        if (hasView()) resetView() // 重建先于暴露：摘父 + destroy 在 factory 返回之前
        val v = view()
        (v.parent as? ViewGroup)?.removeView(v)
        return v
    }

    /** 装载激活内容（布局落定后由激活层调；主线程挂起等两帧拿真实尺寸，防旧尺寸焊死初始视口）。 */
    suspend fun awaitLayoutAndLoad(activation: RichActivation) {
        withFrameNanos { }
        withFrameNanos { }
        load(activation)
    }

    /** 刷新钮：标记待重截 + reload 活页（reload 不压历史栈，否则手势返回退到刷新前同一页）。 */
    fun refresh() {
        activationSpec?.let { spec ->
            if (pendingRecapture.none { it.id == spec.id }) pendingRecapture += spec
        }
        view().reload()
    }

    /**
     * 定格钮（快照一屏化与手动定格 D2）：抓活页当前 DOM（[RichFreezeCapture] 克隆序列化——
     * **零活页副作用**，失败路径原样保留）→ 帽检（超帽 DOM 拒收，旧快照不动）→ 暂存 + 顶掉同块
     * 刷新标记（定格是更新的用户意图）→ 返回 **true = 已暂存**（调用方随即收层；结算在 [drain]——
     * 管线与激活层共享实例，层收视图才空闲，与刷新键同款时序纪律）。失败 = false：活页原地保留。
     */
    suspend fun freeze(): Boolean {
        val spec = activationSpec ?: return false
        val dom = RichFreezeCapture.captureLiveDocument(view()) ?: run {
            MineLog.w(TAG_SESSION, "定格失败：DOM 抓取空回传（旧快照保留）")
            return false
        }
        RichHtmlGuard.rejectReason(dom)?.let {
            MineLog.w(TAG_SESSION, "定格拒绝：$it（DOM 超帽，旧快照保留）")
            return false
        }
        pendingFreeze.removeAll { it.first.id == spec.id }
        pendingRecapture.removeAll { it.id == spec.id }
        pendingFreeze += spec to dom
        return true
    }

    /** 手势返回 = 页内历史回退；无历史 = 无操作（退出只认激活层左上钮）。 */
    fun back() {
        val v = view()
        if (v.canGoBack()) v.goBack()
    }

    /** 收层：清 spec + 结算待重截。 */
    fun clear() {
        activationSpec = null
        drain()
    }

    /**
     * 待重截/待定格结算：定格走 [RichContentCoordinator.capture]（**同键覆盖**，不删旧帧——
     * 覆盖写本身即防垃圾，且删-建窗内不闪空）；刷新**先删旧帧再重渲染**（删后必 miss ⇒ 管线真渲
     * 并 put 新代；渲染失败 = 无条目、卡走 Failed/placeholder 宁缺勿假）。刷新与定格同块并存时
     * 定格胜出（刷新弃置）。时机在退出后：管线与激活层共享实例，层收视图才空闲。
     */
    private fun drain() {
        if (pendingRecapture.isEmpty() && pendingFreeze.isEmpty()) return
        val freezes = pendingFreeze.toList()
        val specs = pendingRecapture.filter { r -> freezes.none { it.first.id == r.id } }
        pendingFreeze.clear()
        pendingRecapture.clear()
        scope.launch {
            for ((spec, dom) in freezes) coordinator.capture(spec, dom)
            for (spec in specs) {
                store.remove(
                    RichContentSnapshotStore.Key(
                        language = spec.language,
                        sourceHash = spec.sourceHash,
                        themeStamp = spec.themeStamp,
                        widthPx = spec.widthPx,
                    ),
                )
                coordinator.cancel(spec.id) // Ready+同代次会被幂等门拒，先归零
                coordinator.request(spec)
            }
        }
    }
}

/** A 类快照 SVG 包壳直载文档（透明底 + 视口契约 meta）。 */
internal fun wrapSvgDocument(svg: String): String = buildString {
    append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<style>html,body{margin:0;padding:0;background:transparent;}svg{display:block;}</style>")
    append("</head><body>").append(svg).append("</body></html>")
}

private const val TAG_SESSION = "RichRepro" // TODO(debug) 复现诊断，结案后移除

/** 活页就绪超时（保罩转 Failed 的上限；面板装载真机 <1s，6s = 宽松失败安全）。 */
internal const val ACTIVATION_LIVE_TIMEOUT_MS = 6_000L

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

// 激活层会话控制器：负责视图 acquire、布局落定后装载、刷新重截标记、手势返回、退出结算。
// 刷新 = 标记待重截 + reload 活页，退出结算时先删旧帧再强制重渲；定格 = 抓活页 DOM 暂存，收层时经协调器同键覆盖落仓。
internal class RichActivationSession(
    private val scope: CoroutineScope,
    private val view: () -> WebView,
    private val resetView: () -> Unit,
    private val hasView: () -> Boolean,
    private val store: RichContentSnapshotStore,
    private val coordinator: RichContentCoordinator,
    private val load: suspend (RichActivation) -> Unit,
) {

    // 当前激活会话 spec（刷新重截要键五元组；收层清空）。
    var activationSpec: RichRenderSpec? = null

    private val pendingRecapture = mutableListOf<RichRenderSpec>()

    // 待定格条目：抓取的 DOM 暂存到收层结算（blockId 去重，后到顶先到）。
    private val pendingFreeze = mutableListOf<Pair<RichRenderSpec, String>>()

    // 首帧隔离活态机：gen 代次令牌验身一切迟到回调；撤罩唯一条件 = 本次代次视觉就绪回调；
    // 失败/超时保罩转 Failed + 重试出口。
    private val _liveState = MutableStateFlow<RichActivationLiveState>(RichActivationLiveState.Masked)
    val liveState: StateFlow<RichActivationLiveState> = _liveState
    private var gen = 0L
    private var loadArmedGen = -1L // 装载已发出的代次（装载前的迟到 pageFinished 不配撤罩）
    private var liveWaitJob: Job? = null

    // 新激活开始：代次 +1 + 罩复位（遮罩由层同帧前置）。
    fun begin(spec: RichRenderSpec): Long {
        gen++
        loadArmedGen = -1L
        liveWaitJob?.cancel()
        _liveState.value = RichActivationLiveState.Masked
        activationSpec = spec
        return gen
    }

    // 装载已发出（loadUrl/loadDataWithBaseURL 之后）：此后本次代次的 pageFinished 才配 arm 就绪链。
    fun markLoadStarted(loadedGen: Long) {
        if (loadedGen == gen) loadArmedGen = loadedGen
    }

    // 面板/壳页 commit（onPageFinished 路由）：验代次 + 验装载已发 ⇒ 挂视觉就绪回调 + 超时保罩job。
    fun notePageCommitted(view: WebView, url: String) {
        if (gen != loadArmedGen || _liveState.value is RichActivationLiveState.Live) return
        val g = gen
        view.postVisualStateCallback(
            g,
            object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    // 提交时的视觉状态已绘制；验代次防旧激活迟到撤新罩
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
        MineLog.w(TAG_SESSION, "激活罩: arm gen=$g url=${url.take(40)}")
    }

    // 主帧装载错误：本次代次且仍在罩内 ⇒ 保罩转 Failed（重试 = reload 重走就绪链）。
    fun noteLoadFailed(reason: String) {
        if (_liveState.value is RichActivationLiveState.Masked) {
            _liveState.value = RichActivationLiveState.Failed(reason)
        }
    }

    // 重试：罩复位 + reload（代次不变 = 同一激活）。
    fun retryLive(view: () -> WebView) {
        if (_liveState.value !is RichActivationLiveState.Failed) return
        _liveState.value = RichActivationLiveState.Masked
        view().reload()
    }

    // 收层：代次作废（迟到回调全弃）+ 超时job 撤 + 罩复位。
    fun endActivation() {
        gen++
        loadArmedGen = -1L
        liveWaitJob?.cancel()
        _liveState.value = RichActivationLiveState.Masked
    }

    // 激活层 AndroidView 工厂（主线程）：只换父不装载（装载时机决定初始视口）；实例在席即销毁换新。
    fun acquire(): WebView {
        if (hasView()) resetView() // 重建先于暴露：摘父 + destroy 在 factory 返回之前
        val v = view()
        (v.parent as? ViewGroup)?.removeView(v)
        return v
    }

    // 装载激活内容（布局落定后由激活层调；挂起等两帧拿真实尺寸，防旧尺寸焊死初始视口）。
    suspend fun awaitLayoutAndLoad(activation: RichActivation) {
        withFrameNanos { }
        withFrameNanos { }
        load(activation)
    }

    // 刷新钮：标记待重截 + reload 活页（reload 不压历史栈，手势返回才不会退到刷新前同一页）。
    fun refresh() {
        activationSpec?.let { spec ->
            if (pendingRecapture.none { it.id == spec.id }) pendingRecapture += spec
        }
        view().reload()
    }

    // 定格钮：抓活页当前 DOM（零活页副作用），帽检拒收超帽 DOM，暂存并顶掉同块刷新标记；
    // 返回 true = 已暂存（调用方随即收层，结算在 drain）；失败 = false，活页原地保留。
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

    // 手势返回 = 页内历史回退；无历史 = 无操作（退出只认激活层左上钮）。
    fun back() {
        val v = view()
        if (v.canGoBack()) v.goBack()
    }

    // 收层：清 spec + 结算待重截。
    fun clear() {
        activationSpec = null
        drain()
    }

    // 待重截/待定格结算：定格走 capture 同键覆盖；刷新先删旧帧再重渲染（失败则走 Failed/占位）。
    // 定格与刷新同块并存时定格胜出；时机在退出后（层收视图管线才空闲）。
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

// A 类快照 SVG 包壳直载文档（透明底 + 视口契约 meta）。
internal fun wrapSvgDocument(svg: String): String = buildString {
    append("<!DOCTYPE html><html><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<style>html,body{margin:0;padding:0;background:transparent;}svg{display:block;}</style>")
    append("</head><body>").append(svg).append("</body></html>")
}

private const val TAG_SESSION = "RichRepro"

// 活页就绪超时（保罩转 Failed 的上限）。
internal const val ACTIVATION_LIVE_TIMEOUT_MS = 6_000L

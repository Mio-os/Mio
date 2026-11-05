package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import java.security.MessageDigest

// 富内容协调器的数据契约：纯 JVM 零 Android，WebView 隔在引擎实现侧，本文件全部 JVM 可测。

// 块标识主键：messageId + partIndex + 文档内第 N 个 pre 块，重解析下序号稳定。
internal data class RichBlockId(
    val messageId: String,
    val partIndex: Int,
    val ordinal: Int,
) {
    val key: String get() = "$messageId:$partIndex:$ordinal"
}

// 渲染任务 = 快照缓存键的原料：source/widthPx/themeStamp 任一变 ⇒ revision 变 ⇒ 新代次。
// language 由路由层归一（html/htm → html；mermaid → mermaid），协调器不猜。
internal data class RichRenderSpec(
    val id: RichBlockId,
    val language: String,
    val source: String,
    val widthPx: Int,
    val themeStamp: String = "",
) {
    val sourceHash: String = sha256Hex(source)
    val revision: String = "$sourceHash|$widthPx|$themeStamp"
}

// 渲染产物：A 类 = svg 矢量原文；B 类 = raster 位图句柄（引擎层类型，协调器不解释）。
internal data class RichSnapshotPayload(
    val kind: Kind,
    // 宽高比（宽/高）：快照卡定高唯一依据。
    val aspectRatio: Float,
    val svg: String? = null,
    val raster: Any? = null,
    val meta: Map<String, String> = emptyMap(),
) {
    enum class Kind { Svg, Raster }
}

// 激活请求（双入口汇聚）：spec + Ready 快照产物，宿主凭此组装激活层会话。
internal data class RichActivationRequest(
    val spec: RichRenderSpec,
    val payload: RichSnapshotPayload,
)

// 激活层会话（唯一在席，新请求顶旧会话）：A 类 = SVG，B 类 = 原文，互斥二选一；gen = 代次令牌。
internal data class RichActivation(
    val title: String,
    val svg: String?,
    val html: String?,
    val gen: Long = 0L,
)

// 激活层活页就绪态：就绪以本次代次 postVisualStateCallback 为准；失败/超时给明确错误面 + 重试出口。
internal sealed interface RichActivationLiveState {
    // 装载中（白底面板 + chrome）。
    data object Masked : RichActivationLiveState

    // 本次代次活页视觉就绪。
    data object Live : RichActivationLiveState

    // 装载失败或超时：错误面 + 重试。
    data class Failed(val reason: String) : RichActivationLiveState
}

// 单块任务生命周期：等待/执行 + 三种终态（UI 维度归卡片层，实例维度归宿主）。
internal sealed interface RichBlockState {
    // 未请求（初始 / 已取消）。
    data object Idle : RichBlockState

    // 等待：settle 去抖窗口内或已入队。
    data object Pending : RichBlockState

    // 执行：引擎在跑。
    data object Rendering : RichBlockState

    // 成功（终态）：快照可上卡。
    data class Ready(val payload: RichSnapshotPayload) : RichBlockState

    // 失败/超时（终态）：降级定格为源码卡；同代次不自动重试。
    data class Failed(val reason: String) : RichBlockState
}

// 协调器参数：settle 去抖窗 + 按语言的首结果截止。
internal class RichCoordinatorConfig(
    val settleMs: Long = 150L,
    val deadlineMs: (language: String) -> Long = { if (it == "mermaid") 10_000L else 15_000L },
)

// 渲染引擎抽象（③ 层的唯一 IO 面）：实现方负责串行/互斥与快照缓存先查（命中零 WebView）；
// 取消为协作式——迟到结果由协调器的代次护栏丢弃。document = 定格通道实载文档（null = spec.source 即文档）。
internal interface RichRenderEngine {
    suspend fun render(spec: RichRenderSpec, document: String? = null): RichSnapshotPayload
}

// 队列任务条目：spec = 缓存键原料；document = 定格通道实载文档（null = 常规渲染）。
internal data class RichRenderJob(
    val spec: RichRenderSpec,
    val document: String? = null,
)

// 渲染宽度桶：128px 向上取整；同桶内实宽变化命中缓存零重渲，跨桶新键重渲（上取整保证快照只缩不放）。
internal fun renderWidthBucket(rawPx: Int, step: Int = 128): Int =
    (((rawPx.coerceAtLeast(1)) + step - 1) / step) * step

// 快照位图单边硬上限：超长文档截首区。
internal const val MAX_SNAPSHOT_SIDE_PX = 4096

// 一屏规则截高：min(文档内容高, 一屏高)；不足一屏按实际高收，超过封顶一屏（看全文走激活层）。
internal fun captureHeightPx(contentPx: Int, widthPx: Int, screenAspect: Float): Int {
    val oneScreen = (widthPx * screenAspect.coerceAtLeast(0f)).toInt().coerceAtLeast(1)
    return contentPx.coerceAtLeast(1).coerceAtMost(minOf(oneScreen, MAX_SNAPSHOT_SIDE_PX))
}

private fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { "%02x".format(it) }
}

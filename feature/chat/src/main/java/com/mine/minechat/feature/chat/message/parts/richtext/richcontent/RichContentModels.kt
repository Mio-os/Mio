package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import java.security.MessageDigest

/**
 * 富内容协调器的数据契约（方案 §3.3 / §3.4；纯 JVM 零 Android——WebView 隔在 [RichRenderEngine]
 * 实现侧，协调器与本文件全部 JVM 可测）。
 */

/** 块标识（D7 代次护栏的主键）：messageId + partIndex + 文档内第 N 个 pre 块——重解析下前缀不变 ⇒ 序号稳定。 */
internal data class RichBlockId(
    val messageId: String,
    val partIndex: Int,
    val ordinal: Int,
) {
    val key: String get() = "$messageId:$partIndex:$ordinal"
}

/**
 * 渲染任务（= 快照缓存键的原料，D8 五元组去掉渲染器版本——版本归引擎/缓存层自知）：
 * [source]+[widthPx]+[themeStamp] 任一变 ⇒ [revision] 变 ⇒ 新代次。
 * [language] 由路由层归一（html/htm → html；mermaid → mermaid），协调器不猜。
 */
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

/**
 * 渲染产物（D12 两分 + M2 ② 原生档）：A 类 = [svg] 矢量原文；B 类脏档 = [raster] 位图句柄
 * （引擎层类型，协调器不解释）；**B 类净档 = [nativeBlocks] 块级树**（T11 起活性检测干净 ⇒
 * ② 原生渲染零 WebView——进程内 WebView 实例数 = 0 即 M2 验收线）。净档不落快照仓
 * （树在内存可秒级重译，缓存层只认 svg/raster）。
 */
internal data class RichSnapshotPayload(
    val kind: Kind,
    /**
     * 宽高比（宽/高）——③ 快照卡定高唯一依据（消除异步高度量测，D4）。
     * **Native 档无意义**（② 原生布局内在量高，卡不预留）——固定 1f 占位。
     */
    val aspectRatio: Float,
    val svg: String? = null,
    val raster: Any? = null,
    /** ② 原生档：块级树（[RichHtmlRenderer] 翻译产物；渲染端 [RichHtmlContent] 直消费）。 */
    val nativeBlocks: List<RichHtmlBlock>? = null,
    val meta: Map<String, String> = emptyMap(),
) {
    enum class Kind { Svg, Raster, Native }
}

/** 激活请求（双入口汇聚）：spec（语言/来源）+ Ready 快照产物——宿主凭此组装激活层会话。 */
internal data class RichActivationRequest(
    val spec: RichRenderSpec,
    val payload: RichSnapshotPayload,
)

/**
 * 激活会话（D6 UI 维度；唯一在席——新请求顶旧会话）。A 类 = SVG；B 类 = 原文（互斥二选一）。
 * （原住 RichContentHost；T12 起挪模型文件——宿主行数门。）
 */
internal data class RichActivation(
    val title: String,
    val svg: String?,
    val html: String?,
)

/** 单块任务生命周期（D6 维度二；等待/执行 + 三种终态——UI 维度〔快照卡/激活层〕归卡片层，实例维度归宿主）。 */
internal sealed interface RichBlockState {
    /** 未请求（初始 / 已取消）。 */
    data object Idle : RichBlockState

    /** 等待：settle 去抖窗口内或已入队（流式门）。 */
    data object Pending : RichBlockState

    /** 执行：引擎在跑。 */
    data object Rendering : RichBlockState

    /** 成功（终态）：快照可上卡。 */
    data class Ready(val payload: RichSnapshotPayload) : RichBlockState

    /** 失败/超时（终态，降级定格为源码卡；同代次不自动重试——换内容/宽度才触发新代次）。 */
    data class Failed(val reason: String) : RichBlockState
}

/** 协调器参数：settle 去抖窗（= 高亮 B 去抖同款 50ms）+ 按语言的首结果截止（初值待 spike 校正，D19）。 */
internal class RichCoordinatorConfig(
    val settleMs: Long = 50L,
    val deadlineMs: (language: String) -> Long = { if (it == "mermaid") 10_000L else 15_000L },
)

/**
 * 渲染引擎抽象（③ 层的唯一 IO 面）：实现方 = A 壳 / B 类直载 + 快照缓存命中（T5 缓存在引擎侧先查，
 * 命中零 WebView）。**串行/互斥归实现方**（单 WebView 实例物理约束）；取消 = 协作式——已派发的原生
 * 调用不可中止，迟到结果由协调器的代次护栏丢弃（坑点 #2 的「作废 ≠ 中止」语义）。
 */
internal interface RichRenderEngine {
    suspend fun render(spec: RichRenderSpec): RichSnapshotPayload
}

/**
 * ③ 渲染**宽度桶**（D8 机理两分 / 台账 T13）：128px 向上取整。同桶内实宽变化（滚动条
 * 插入/微抖/折叠态差）⇒ revision 不变 ⇒ 命中缓存**显示级缩放零重渲**；跨桶（转屏/分屏/
 * 字体缩放级差）⇒ 新键重渲。**上取整**保证渲染宽恒 ≥ 实宽 ⇒ 快照只缩不放（清晰度守恒）。
 * ② 净档树翻译与宽无关，但 revision 含桶宽 ⇒ 同桶零重译、跨桶重译（毫秒级，天然无害）。
 */
internal fun renderWidthBucket(rawPx: Int, step: Int = 128): Int =
    (((rawPx.coerceAtLeast(1)) + step - 1) / step) * step

private fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.take(8).joinToString("") { "%02x".format(it) }
}

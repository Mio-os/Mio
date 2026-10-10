package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ② 原生分派引擎（台账 T11，方案 §3.5 / D2 三档路由落地）：B 类 html 的**判净分派**——
 * 活性检测干净 ⇒ ② [RichHtmlRenderer] 翻译成块级树（**零 WebView**，M2 验收线 =
 * 干净块进程内 WebView 实例数 = 0）；脏 ⇒ 委托 [fallback]（③ 直载 + 快照缓存链）。
 *
 * 设计要点：
 *  - **判净/翻译都在 [Dispatchers.Default]**（jsoup 两趟解析 = CPU 面，不落主线程——
 *    协调器 worker 挂 Main.immediate， WebView 引擎自己 withContext(Main)，本引擎对称地
 *    把 CPU 面甩 Default）；
 *  - **净档绕过快照仓**：[fallback]（缓存装饰引擎）只在脏分支被调用 ⇒ 净档零盘访问零旧
 *    PNG 幽灵（T7 教训——M1 时代脏净未分时落仓的缓存不会反过来劫持净档）；树在内存，
 *    重译 = 毫秒级（512KB 帽内的典型卡 ≪ 首帧预算）；
 *  - **误判代价不对称沿用**（检测器口径）：误脏多走一次 WebView 渲染仍正确，误净只会把
 *    交互物渲染成惰性 UI——宁紧勿松。
 */
internal class RichHtmlNativeEngine(
    private val fallback: RichRenderEngine,
) : RichRenderEngine {

    override suspend fun render(spec: RichRenderSpec): RichSnapshotPayload {
        val nativeBlocks = withContext(Dispatchers.Default) {
            // 判净与翻译一跳出主线程；脏 = null 走 ③（WebView 链自己会切 Main）
            if (RichContentActivityDetector.detect(spec.source).dirty) {
                null
            } else {
                RichHtmlRenderer.translate(spec.source)
            }
        }
        return nativeBlocks?.let { blocks ->
            RichSnapshotPayload(kind = RichSnapshotPayload.Kind.Native, aspectRatio = 1f, nativeBlocks = blocks)
        } ?: fallback.render(spec)
    }
}

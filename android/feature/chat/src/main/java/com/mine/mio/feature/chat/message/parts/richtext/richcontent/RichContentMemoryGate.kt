package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import com.mine.mio.core.contentui.render.ContentRenderMemoryGate
import com.mine.mio.core.contentui.render.MarkdownImageAspectCache
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

// 渲染与富内容内存压力总转发门：app 壳 onTrimMemory 与轻量 L0 磁盘索引预热的统一入口；宿主惰性自注册，未建 = 零创建副作用。
// public（app 壳直调；方向 app → feature:chat → core:contentui 合规）。
object RichContentMemoryGate {

    @Volatile
    internal var host: RichContentHost? = null

    private val sessionTrimmers = CopyOnWriteArrayList<WeakReference<(Int) -> Unit>>()

    /** 注册会话层内存裁剪回调（弱引用持有，调用方需强引用回调本体以匹配自身生命周期，防测试/子代理宿主泄漏）。 */
    internal fun registerSessionTrimmer(trimmer: (Int) -> Unit) {
        sessionTrimmers.removeAll { it.get() == null || it.get() === trimmer }
        sessionTrimmers.add(WeakReference(trimmer))
    }

    /** 后台 IO 预热 Markdown 外链图片宽高比 L0 磁盘镜像（幂等，零主线程 IO）。 */
    fun installImageAspectCache(cacheDir: File) {
        MarkdownImageAspectCache.install(File(cacheDir, "markdown_image_aspects.tsv"))
    }

    // app 壳转发（主线程——onTrimMemory 的系统契约）。
    fun onTrimMemory(level: Int) {
        ContentRenderMemoryGate.onTrimMemory(level)
        host?.onTrimMemory(level)
        var hasCleared = false
        for (ref in sessionTrimmers) {
            val cb = ref.get()
            if (cb != null) cb(level) else hasCleared = true
        }
        if (hasCleared) {
            sessionTrimmers.removeAll { it.get() == null }
        }
    }
}

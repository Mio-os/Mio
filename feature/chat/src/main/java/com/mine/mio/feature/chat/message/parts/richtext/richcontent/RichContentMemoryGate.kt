package com.mine.mio.feature.chat.message.parts.richtext.richcontent

import com.mine.mio.core.contentui.render.ContentRenderMemoryGate

// 渲染与富内容内存压力总转发门：app 壳 onTrimMemory 的统一入口；宿主惰性自注册，未建 = 零创建副作用。
// public（app 壳直调；方向 app → feature:chat → core:contentui 合规）。
object RichContentMemoryGate {

    @Volatile
    internal var host: RichContentHost? = null

    // app 壳转发（主线程——onTrimMemory 的系统契约）。
    fun onTrimMemory(level: Int) {
        ContentRenderMemoryGate.onTrimMemory(level)
        host?.onTrimMemory(level)
    }
}

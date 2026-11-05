package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

// 富内容内存压力门：app 壳 onTrimMemory 的转发入口；宿主惰性自注册，未建 = 零动作零创建副作用。
// public（app 壳直调；方向 app → feature:chat 合规）；阶梯本体在宿主 onTrimMemory。
object RichContentMemoryGate {

    @Volatile
    internal var host: RichContentHost? = null

    // app 壳转发（主线程——onTrimMemory 的系统契约）。
    fun onTrimMemory(level: Int) {
        host?.onTrimMemory(level)
    }
}

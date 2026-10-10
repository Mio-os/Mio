package com.mine.minechat.feature.chat.message.parts.richtext.richcontent

/**
 * 富内容**内存压力门**（台账 T13，方案「停预热→清可重建→释放空闲」阶梯的 app 壳入口）：
 * app Application 的 `onTrimMemory` 转发进来；宿主惰性自注册（[RichContentHost] init），
 * 未建 = 无可释放资产 = 零动作零创建副作用（不对 Koin 主动解析——解析即建实例，反向破坏惰性）。
 *
 * public（app 壳直调；方向 app → feature:chat 合规）；阶梯本体在宿主 `onTrimMemory`。
 */
object RichContentMemoryGate {

    @Volatile
    internal var host: RichContentHost? = null

    /** app 壳转发（主线程——onTrimMemory 的系统契约）。 */
    fun onTrimMemory(level: Int) {
        host?.onTrimMemory(level)
    }
}

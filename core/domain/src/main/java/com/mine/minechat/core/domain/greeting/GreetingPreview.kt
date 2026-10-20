package com.mine.minechat.core.domain.greeting

/**
 * 开场白预览态值对象（自 feature:chat ChatGreetingSeeder 下沉的纯下标算术，2026-10-20）：
 * 宏解析后的全部版本（[texts] 首位 = 主开场白、其余 = 备用）+ 当前预览版本下标。
 * 不可变，[swiped] / [edited] 返回新实例；空实例（texts 空）= 无待发开场白。
 * 懒播种语义：本对象只活在内存预览期，落库时刻由 [GreetingSeeder.persistPending] 消费。
 */
data class GreetingPreview(
    val texts: List<String> = emptyList(),
    val selectedIndex: Int = 0,
) {

    /** 无待发开场白（落库方拒播、投影方清气泡的统一判据）。 */
    val isEmpty: Boolean get() = texts.isEmpty()

    /** 当前预览版本的文本（越界防御性回落空串；空实例为空串）。 */
    val current: String get() = texts.getOrElse(selectedIndex) { "" }

    /** 左右切换版本（钳在边界内；越界 / 空实例原样返回）。 */
    fun swiped(delta: Int): GreetingPreview {
        if (texts.isEmpty()) return this
        val target = (selectedIndex + delta).coerceIn(0, texts.lastIndex)
        return if (target == selectedIndex) this else copy(selectedIndex = target)
    }

    /** 编辑当前预览版本文本（只改当前位，其余版本不动；空实例原样返回）。 */
    fun edited(newText: String): GreetingPreview {
        if (texts.isEmpty()) return this
        return copy(texts = texts.toMutableList().also { it[selectedIndex] = newText })
    }
}

package com.mine.minechat.core.domain.greeting

// 开场白预览态：宏解析后的全部版本（首位为主开场白）+ 当前预览版本下标；落库时由 GreetingSeeder.persistPending 消费。
data class GreetingPreview(
    val texts: List<String> = emptyList(),
    val selectedIndex: Int = 0,
) {

    // 无待发开场白（落库方拒播、投影方清气泡的统一判据）
    val isEmpty: Boolean get() = texts.isEmpty()

    // 当前预览版本的文本
    val current: String get() = texts.getOrElse(selectedIndex) { "" }

    // 左右切换版本（钳在边界内）
    fun swiped(delta: Int): GreetingPreview {
        if (texts.isEmpty()) return this
        val target = (selectedIndex + delta).coerceIn(0, texts.lastIndex)
        return if (target == selectedIndex) this else copy(selectedIndex = target)
    }

    // 编辑当前预览版本文本
    fun edited(newText: String): GreetingPreview {
        if (texts.isEmpty()) return this
        return copy(texts = texts.toMutableList().also { it[selectedIndex] = newText })
    }
}
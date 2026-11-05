package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook

// 世界书四路收集：把库中已归一的 WorldBook 按来源（角色/全局/会话/人格）展平为条目桶，供合并阶段消费。
// 条目级 enabled 过滤在 merge 之后由调用方做；书级开关不消费（ST 无库级开关语义）。
object WorldBookCollector {

    // chat/persona 为预留路（v1 默认空桶）。
    fun collect(
        characterBooks: List<WorldBook>,
        globalBooks: List<WorldBook>,
        chatBooks: List<WorldBook> = emptyList(),
        personaBooks: List<WorldBook> = emptyList(),
    ): WorldBookBuckets = WorldBookBuckets(
        character = flatten(characterBooks, WorldBookSource.CHARACTER),
        global = flatten(globalBooks, WorldBookSource.GLOBAL),
        chat = flatten(chatBooks, WorldBookSource.CHAT),
        persona = flatten(personaBooks, WorldBookSource.PERSONA),
    )

    // 展平为条目；条目级过滤在 merge 之后由调用方做。
    private fun flatten(books: List<WorldBook>, source: WorldBookSource): List<WorldInfoEntry> =
        books.flatMap { book -> book.entries.map { WorldInfoEntry.from(it, source) } }
}

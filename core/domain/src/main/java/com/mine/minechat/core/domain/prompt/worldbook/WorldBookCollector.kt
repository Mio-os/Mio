package com.mine.minechat.core.domain.prompt.worldbook

import com.mine.minechat.core.model.WorldBook

/**
 * 四路收集（对照 worldinfo.py collect()，方案.md §3.6）。
 *
 * 与 Python 的边界差异：Python 从配置文件路径加载 lorebook JSON 并现场归一
 * （norm_card_entry / norm_lorebook_entry 的字段怪癖属**导入边界**，归阶段 G 卡解析）；
 * MineChat 的世界书已在库中归一为 [WorldBook]/[WorldBookEntry] 领域模型，收集 = 按来源展平。
 *
 * 开关层级（两道闸）：
 *  1. 会话快照总开关 `SessionConfig.worldBookEnabled`（无会话才回退助手）—— 查询层（调用方决定传不传私有书，阶段 F）；
 *  2. 条目级 [WorldInfoEntry.enabled] —— 合并后过滤（对照 assembler `only_enabled`，
 *     调用方在 [WorldBookMerger.merge] 与 applyOverrides 之后 `filter { it.enabled }`）。
 *
 * 书级 `WorldBook.enabled` **不消费**：ST lorebook JSON 无库级开关（见 [StLorebookMapper]），
 * 该字段属 MineChat 早期自创、无 UI 后成休眠字段——全局书用不用由助手绑定/解绑决定，
 * 助手私有书就一本内置书，书级闸只会造成「绑了却不生效」的静默失效。
 *
 * 桶内顺序 = 传入书列表顺序 × 书内条目顺序（对照 Python 文件加载序；卡内嵌书与角色关联书
 * 同入 [WorldBookSource.CHARACTER] 桶，卡内嵌在前——调用方按此序传书）。
 */
object WorldBookCollector {

    /** chat/persona 为预留路（v1 无聊天级书/人格系统，默认空桶）。 */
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

    /** 展平为条目（书级开关已退役，见 KDoc；条目级过滤在 merge 之后由调用方做）。 */
    private fun flatten(books: List<WorldBook>, source: WorldBookSource): List<WorldInfoEntry> =
        books.flatMap { book -> book.entries.map { WorldInfoEntry.from(it, source) } }
}

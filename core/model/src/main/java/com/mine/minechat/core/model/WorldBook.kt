package com.mine.minechat.core.model

/**
 * 世界书（SillyTavern World Info / lorebook）：按关键词激活、注入提示词的资料库。
 *
 * 归一化存储（见 design/功能/ST组装管线/方案.md §3.3）：
 *  - 头表 `world_books`：[id] / [name] / [ownerAssistantId] / [enabled]；
 *  - 明细表 `world_book_entries`：[entries]。
 *
 * 归属由 [ownerAssistantId] 决定：
 *  - `null` = 全局共享库（助手通过连接表 `assistant_world_book` 引用才生效，绑定=用 / 解绑=停）；
 *  - 非 null = 该助手私有——**单内置书语义**：每个助手至多一本（对齐 ST 角色卡内嵌
 *    `character_book` 一卡一书），入口直接进书详情，不经列表页（仓库 `ensurePrivateBook` 保证）。
 *
 * [enabled] 为**休眠字段**：ST lorebook JSON 无库级开关（见 StLorebookMapper），MineChat
 * 亦无 UI、管线不过滤——保留仅为免重建 `world_books` 表；启停语义由绑定关系与条目级
 * [WorldBookEntry.enabled] 承担。
 */
data class WorldBook(
    val id: String,
    val name: String,
    /** null=全局共享；非 null=该助手私有（owner_assistant_id，单内置书）。 */
    val ownerAssistantId: String? = null,
    val enabled: Boolean = true,
    val entries: List<WorldBookEntry> = emptyList(),
)

/**
 * 世界书条目：对应 ST World Info 的单条 entry（worldinfo.py norm_card_entry / norm_lorebook_entry）。
 *
 * 激活语义（见方案.md §5 坑点 3/4，worldinfo.py activate）：
 *  - [constant]=true 常驻直接激活；
 *  - 无 [keys] 且非常驻 → 跳过（'has no keys defined'）；
 *  - [selective]=true 时副关键词 [keysecondary] 配合 [selectiveLogic] 判定。
 *
 * 关键词匹配语义 = ST world-info.js matchKeys：斜杠 `/re/flags` 格式才当正则（自带旗标、
 * 覆盖一切选项），否则纯文本子串 × [caseSensitive] × [matchWholeWords]（见 domain WorldBookActivator）。
 *
 * [position] 八位注入点见 [WorldInfoPosition]；[sortOrder] 即 ST 的 order（排序用，降序 sort + unshift，见坑点 1）。
 */
data class WorldBookEntry(
    /** 条目自身 id（ST 的 uid），书内唯一。 */
    val entryId: String,
    val title: String = "",
    /** 主关键词（值对象，对应 keys_json）。 */
    val keys: List<String> = emptyList(),
    /** 副关键词（值对象，对应 keysecondary_json）。 */
    val keysecondary: List<String> = emptyList(),
    val content: String = "",
    val enabled: Boolean = true,
    val constant: Boolean = false,
    val selective: Boolean = false,
    /** 副关键词逻辑：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL（对齐 worldinfo.py LOGIC）。 */
    val selectiveLogic: Int = 0,
    val position: WorldInfoPosition = WorldInfoPosition.AFTER,
    /** @深度注入的深度（position=AT_DEPTH 时生效）。 */
    val depth: Int = 4,
    /** 深度注入角色：0=system 1=user 2=assistant（assembler.py group_depth）。 */
    val role: Int = 0,
    /** ST 的 insertion_order / order（排序键，默认 100）。 */
    val sortOrder: Int = 100,
    val probability: Int = 100,
    val useProbability: Boolean = false,
    /** 大小写敏感（ST extensions.case_sensitive；false=不敏感比对，缺省 false ≡ ST 全局默认）。 */
    val caseSensitive: Boolean = false,
    /** 匹配完整单词（ST extensions.match_whole_words；单词 key 走 \W 边界，多词 key 退化为子串）。 */
    val matchWholeWords: Boolean = false,
)

/**
 * 世界书注入位置（8 位，对齐 worldinfo.py `POS` / 方案.md §4.3）。
 *
 * [code] 是存库整数值（world_book_entries.position）。MR 把 8 位塌成 3 位，本方案保留完整 8 位分发。
 */
enum class WorldInfoPosition(val code: Int) {
    /** 0 角色定义前（worldInfoBefore 槽）。 */
    BEFORE(0),

    /** 1 角色定义后（worldInfoAfter 槽）。 */
    AFTER(1),

    /** 2 作者注记顶。 */
    AN_TOP(2),

    /** 3 作者注记底。 */
    AN_BOTTOM(3),

    /** 4 @深度（进聊天历史，setExtensionPrompt IN_CHAT）。 */
    AT_DEPTH(4),

    /** 5 示例消息顶。 */
    EM_TOP(5),

    /** 6 示例消息底。 */
    EM_BOTTOM(6),

    /** 7 输出口（{{outlet}} 宏取值）。 */
    OUTLET(7);

    companion object {
        /** 整数 → 枚举；未知值回落 [AFTER]（ST 默认 position=1）。 */
        fun fromCode(code: Int): WorldInfoPosition =
            entries.firstOrNull { it.code == code } ?: AFTER
    }
}

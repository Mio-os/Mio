package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 世界书（ST World Info）：按关键词激活、注入提示词的资料库；null=全局共享，非 null=助手私有单内置书
@Serializable
data class WorldBook(
    val id: String,
    val name: String,
    // null=全局共享；非 null=该助手私有（单内置书）
    val ownerAssistantId: String? = null,
    val enabled: Boolean = true,
    val entries: List<WorldBookEntry> = emptyList(),
)

// 世界书条目（对齐 ST worldinfo.py entry）：常驻/关键词激活，匹配语义对齐 ST matchKeys
@Serializable
data class WorldBookEntry(
    // 条目自身 id（ST 的 uid），书内唯一
    val entryId: String,
    val title: String = "",
    // 主关键词（对应 keys_json）
    val keys: List<String> = emptyList(),
    // 副关键词（对应 keysecondary_json）
    val keysecondary: List<String> = emptyList(),
    val content: String = "",
    val enabled: Boolean = true,
    val constant: Boolean = false,
    val selective: Boolean = false,
    // 副关键词逻辑：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL（对齐 ST LOGIC）
    val selectiveLogic: Int = 0,
    val position: WorldInfoPosition = WorldInfoPosition.AFTER,
    // @深度注入的深度（position=AT_DEPTH 时生效）
    val depth: Int = 4,
    // 深度注入角色：0=system 1=user 2=assistant
    val role: Int = 0,
    // ST 的 order 排序键（默认 100）
    val sortOrder: Int = 100,
    val probability: Int = 100,
    val useProbability: Boolean = false,
    // 大小写敏感（ST extensions.case_sensitive）
    val caseSensitive: Boolean = false,
    // 匹配完整单词（ST extensions.match_whole_words）
    val matchWholeWords: Boolean = false,
)

// 世界书注入位置（8 位，对齐 worldinfo.py POS；code = 存库整数值）
enum class WorldInfoPosition(val code: Int) {
    // 0 角色定义前
    BEFORE(0),

    // 1 角色定义后
    AFTER(1),

    // 2 作者注记顶
    AN_TOP(2),

    // 3 作者注记底
    AN_BOTTOM(3),

    // 4 @深度（进聊天历史）
    AT_DEPTH(4),

    // 5 示例消息顶
    EM_TOP(5),

    // 6 示例消息底
    EM_BOTTOM(6),

    // 7 输出口（{{outlet}} 宏取值）
    OUTLET(7);

    companion object {
        // 整数 → 枚举；未知值回落 AFTER（ST 默认 position=1）
        fun fromCode(code: Int): WorldInfoPosition =
            entries.firstOrNull { it.code == code } ?: AFTER
    }
}

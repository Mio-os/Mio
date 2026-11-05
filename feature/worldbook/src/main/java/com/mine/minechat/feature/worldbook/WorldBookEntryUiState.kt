package com.mine.minechat.feature.worldbook

import com.mine.minechat.core.model.WorldInfoPosition

// 世界书条目编辑页状态：字段以草稿形式持有，返回时由 VM save() 统一校验回写。
// loaded=true 且 exists=false 表示条目已删除（空态提示）。
data class WorldBookEntryUiState(
    val loaded: Boolean = false,
    val exists: Boolean = false,
    val bookId: String = "",
    val entryId: String = "",
    val title: String = "",
    // 主关键字草稿：每行一个。
    val keysText: String = "",
    // 副关键字草稿：每行一个。
    val keysecondaryText: String = "",
    val content: String = "",
    val constant: Boolean = false,
    val selective: Boolean = false,
    // 副关键词逻辑：0=AND_ANY 1=NOT_ALL 2=NOT_ANY 3=AND_ALL。
    val selectiveLogic: Int = 0,
    // 大小写敏感（false = 双侧 lowercase 比对）。
    val caseSensitive: Boolean = false,
    // 匹配完整单词（单词 key 走边界匹配，多词 key 退化为子串）。
    val matchWholeWords: Boolean = false,
    // 注入位置整数码（见 WorldInfoPosition.code）。
    val positionCode: Int = WorldInfoPosition.AFTER.code,
    val depthText: String = "4",
    // 深度注入角色：0=system 1=user 2=assistant。
    val role: Int = 0,
    val sortOrderText: String = "100",
    val probabilityText: String = "100",
    val useProbability: Boolean = false,
)

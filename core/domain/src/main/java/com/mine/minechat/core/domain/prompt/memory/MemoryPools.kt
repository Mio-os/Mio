package com.mine.minechat.core.domain.prompt.memory

/**
 * 记忆注入池（三级 × 两栏 → 6 个池子），供 `{{memory_*}}` / `{{profile_*}}` 六个宏取值。
 *
 * **每一级一个池子**：池内 = 该级「常驻开关开启」的记忆文件正文，按用户排序拼接（见
 * `MemoryPoolBuilder`）。跨级不做合并——顺序由用户在预设里摆放宏的位置决定，
 * 推荐序 = 会话 → 助手 → 全局（由小到大、由具体到公共）。
 *
 * [session]/[assistant]/[global] = 综合记忆栏（`MemoryCategory.COMPREHENSIVE`）；
 * [profileSession]/[profileAssistant]/[profileGlobal] = 用户画像栏（`MemoryCategory.PROFILE`）。
 *
 * 空串 = 该级该栏无常驻文件，宏展开为空（不产出占位文本）。
 */
data class MemoryPools(
    val session: String = "",
    val assistant: String = "",
    val global: String = "",
    val profileSession: String = "",
    val profileAssistant: String = "",
    val profileGlobal: String = "",
) {
    companion object {
        /** 全空池（无记忆上下文 / 单元测试默认值）。 */
        val EMPTY = MemoryPools()
    }
}

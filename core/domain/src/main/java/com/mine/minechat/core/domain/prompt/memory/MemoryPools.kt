package com.mine.minechat.core.domain.prompt.memory

// 记忆注入池（三级 × 两栏 → 6 个池），供 {{memory_*}} / {{profile_*}} 六宏取值。
// 每级一个池 = 该级常驻记忆正文；跨级不合并，顺序由预设摆位决定，推荐会话 → 助手 → 全局。
data class MemoryPools(
    val session: String = "",
    val assistant: String = "",
    val global: String = "",
    val profileSession: String = "",
    val profileAssistant: String = "",
    val profileGlobal: String = "",
) {
    companion object {
        // 全空池（无记忆上下文 / 单元测试默认值）。
        val EMPTY = MemoryPools()
    }
}

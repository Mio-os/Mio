package com.mine.mio.core.domain.prompt.memory

// 记忆注入池（两层：工作区 / 全局 × 两栏 → 4 个池），供 {{memory_*}} / {{profile_*}} 宏取值。
// 每级一个池 = 该级常驻记忆正文；跨级不合并，顺序由预设摆位决定。
data class MemoryPools(
    val workspace: String = "",
    val global: String = "",
    val profileWorkspace: String = "",
    val profileGlobal: String = "",
) {
    companion object {
        val EMPTY = MemoryPools()
    }
}

package com.mine.mio.core.domain.prompt.macro

// Mio 原生扩展宏表（input / 记忆与画像 6 槽 / skill / knowledge_retrieval）：
// 从通用提示词工程层 TavernMacroResolver 抽离，支持纯净模式关闭或由 MacroProviderRegistry 同名覆盖。
object MioNativeMacros {
    fun resolve(context: MacroContext): Map<String, String> {
        val pools = context.memoryPools
        return linkedMapOf(
            "input" to context.input,
            "memory_session" to pools.session,
            "memory_workspace" to pools.workspace,
            "memory_assistant" to pools.workspace,
            "memory_global" to pools.global,
            "profile_session" to pools.profileSession,
            "profile_workspace" to pools.profileWorkspace,
            "profile_assistant" to pools.profileWorkspace,
            "profile_global" to pools.profileGlobal,
            "skill" to context.skillCatalog,
            "knowledge_retrieval" to "",
        )
    }
}

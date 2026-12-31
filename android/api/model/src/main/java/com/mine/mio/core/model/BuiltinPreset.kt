package com.mine.mio.core.model

// 内置全局预设 id（BootstrapService 幂等插入，共三枚：默认预设 / Code / 整理记忆）。
// builtin_default 同时是 presetId 为空的读时回落落点。
const val BUILTIN_PRESET_ID = "builtin_default"

// 内置编程 Agent 预设（Code）。
const val ZCODE_PRESET_ID = "builtin_zcode"

// 内置记忆整理预设（三级记忆作用域规范）。
const val MEMORY_PRESET_ID = "builtin_memory"

// 内置预设全集：删除保护 / 徽标 / 菜单守卫的统一判据。
val BUILTIN_PRESET_IDS = setOf(
    BUILTIN_PRESET_ID,
    ZCODE_PRESET_ID,
    MEMORY_PRESET_ID,
)

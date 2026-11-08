package com.mine.minechat.core.model

// 内置全局预设 id（BootstrapService 幂等插入）：不可删除，要改 = 复制一份再改；builtin_default 同时是 presetId 为空的读时回落落点
const val BUILTIN_PRESET_ID = "builtin_default"

// 内置开发预设（提炼自 DSH / ZCode 两套 harness 的默认提示词注入，2026-11-07）
const val DSH_PRESET_ID = "builtin_dsh"
const val ZCODE_PRESET_ID = "builtin_zcode"

// 内置插件开发预设（MineChat 插件格式规范——给模型的自扩展知识面，2026-11-08）
const val PLUGIN_DEV_PRESET_ID = "builtin_plugin_dev"

// 内置记忆沉淀预设（2026-11-09 沉淀子代理化：提示词归用户——沉淀纪律住可编辑预设，不再硬编码进代码）
const val MEMORY_PRESET_ID = "builtin_memory"
const val MEMORY_GLOBAL_PRESET_ID = "builtin_memory_global"

// 内置预设全集：删除保护 / 徽标 / 菜单守卫的统一判据
val BUILTIN_PRESET_IDS = setOf(
    BUILTIN_PRESET_ID, DSH_PRESET_ID, ZCODE_PRESET_ID, PLUGIN_DEV_PRESET_ID,
    MEMORY_PRESET_ID, MEMORY_GLOBAL_PRESET_ID,
)

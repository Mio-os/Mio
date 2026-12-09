package com.mine.mio.core.model

// 主库 Agent 配置的所有者类型（二层实时继承：GLOBAL → SESSION，自动化任务单列 AUTOMATION）。
enum class ConfigScope { GLOBAL, SESSION, AUTOMATION }
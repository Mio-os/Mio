package com.mine.mio.core.model

// 主库 Agent 配置的所有者类型（三层：GLOBAL → WORKSPACE 稀疏覆写 → SESSION 创建即独立快照，自动化任务单列 AUTOMATION）。
enum class ConfigScope { GLOBAL, WORKSPACE, SESSION, AUTOMATION }
package com.mine.minechat.core.domain.tool

/**
 * 本地工具组 id（[ToolDefinition.group] / [Assistant.localTools] 共用语义）。
 * knowledge 组常量放 core:domain：feature:tools（分区/开关页）不能依赖 core:knowledge（工具实现处）。
 * 显示名「RAG 搜索」是 UI 文案（RAG 留作技术词汇，方案 §4.2 命名对照表）。
 */
const val KNOWLEDGE_TOOL_ID = "knowledge"

/**
 * 工作环境工具组 id（八件套 `workenv_*` 文件工具；实现在 core:workenv，M1 无 shell）。
 * 常量放 core:domain 同理：feature:tools（分区/开关页）不能依赖 core:workenv。
 * 显示名「工作环境」是 UI 文案；工具名全前缀 `workenv_` 防 bindingTools 的 distinctBy(name) 吞撞名。
 */
const val WORKENV_TOOL_ID = "workenv"

/**
 * 图片生成工具组 id（单件 `generate_image`；实现在 core:tools，`design/功能/图片生成/方案.md` D10）。
 * 常量放 core:domain 同理：feature:tools（分区/开关/绑定页）不能依赖 core:tools。
 * 显示名「图片生成」是 UI 文案。
 */
const val IMAGE_TOOL_ID = "image"

/**
 * 记忆工具组 id（四件 `memory_read/write/edit/delete`；实现在 core:memory，`design/功能/记忆/方案.md` D3）。
 * 常量放 core:domain 同理：feature:tools / feature:memory 不能依赖 core:memory。
 * 显示名「记忆」是 UI 文案；勾组即开关（无独立 enableMemory 布尔）。
 */
const val MEMORY_TOOL_ID = "memory"

/**
 * 子代理工具组 id（单件 `agent_run`；实现在 core:tools，`design/功能/任务代理/方案.md` D10/D14）。
 * 常量放 core:domain 同理：feature:tools（分区/开关页）不能依赖 core:tools。
 * 显示名「子代理」是 UI 文案；勾组即开关（无独立布尔）。spawn 本身不敲审批闸，
 * 子代理内的危险工具（workenv_shell）照走同一 ToolApprovalGate 实例。
 */
const val AGENT_TOOL_ID = "agent"

/** 目标工具组 id（`goal_set` + `goal_complete`；P5 自主推进——收口后自动续跑直到目标完成或预算耗尽）。 */
const val GOAL_TOOL_ID = "goal"

/**
 * 任务清单工具组 id（单件 `todo_write`；实现在 core:tools，`design/功能/工具异步/方案.md` D7/T2）。
 * 常量放 core:domain 同理：feature:tools（分区/开关页）不能依赖 core:tools。
 * 显示名「任务清单」是 UI 文案；清单本体 = 会话级内存态（零持久化），UI 落聊天页进度卡。
 */
const val TODO_TOOL_ID = "todo"

/**
 * 定时唤醒工具组 id（四件套 `schedule_create/list/update/delete`；实现在 core:tools，工具异步 T3）。
 * 常量放 core:domain 同理：feature:tools（分区/开关页）不能依赖 core:tools。
 * 显示名「定时唤醒」是 UI 文案；条目落 JSON 文件（零 DB 迁移），到点由宿主注入显式消息拉起一轮。
 */
const val SCHEDULE_TOOL_ID = "schedule"

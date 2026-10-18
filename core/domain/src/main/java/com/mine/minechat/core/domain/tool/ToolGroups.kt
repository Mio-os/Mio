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

package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 应用与运行层读取的生效配置值。会话仓库从出生基线与当前覆盖解析本对象。
@Serializable
data class SessionConfig(
    // 本地工具勾组 / MCP server 勾选
    val localTools: List<String> = emptyList(),
    // ---- 绑定四件（预设 + 世界书 + 正则） ----
    val presetId: String = "",
    val worldBookEnabled: Boolean = true,
    val worldBookGroupIds: List<String> = emptyList(),
    val regexEnabled: Boolean = true,
    val regexGroupIds: List<String> = emptyList(),
    // ---- 压缩配置（快照后互不相扰） ----
    val compressModelId: String = "",
    // true = 预压缩（后台预热到线秒切），false = 触顶压缩（到线同步压缩）
    val compressPrecompact: Boolean = true,
    val compressTriggerPercent: Int = DEFAULT_COMPRESS_TRIGGER_PERCENT,
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    // 压缩比：折叠区 ÷ 本值 = 摘要目标
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- 其余软引用（死引用读时过滤：查不到 = 该功能按未绑定处理） ----
    val knowledgeBaseId: String = "",
    val workenvId: String = "",
    val imageModelId: String = "",
    val advancedImageProfileId: String = "",
    // 当前层配置生效后的聊天模型引用。
    val chatModelId: String = "",
    // ---- 流程编排：执行模式路由 + 流程图软引用；runMode 永不从 flowId 推导 ----
    // 执行模式（Run 的执行器路由；本会话冻结值）
    val runMode: RunMode = RunMode.DEFAULT,
    // 绑定的流程图 id（软引用，"" = 未绑定；死引用读时过滤）
    val flowId: String = "",
    val workspaceContext: Boolean = false,
    val workspaceBindingId: String = "",
    // 空串 = 跟随当前节点 / 已绑定工作区的默认工作目录；非空 = 用户显式选定的真实目录路径
    val workspaceCwd: String = "",
    // ---- 记忆提取（提示词完全由绑定预设承载，零硬编码提示词、零隐式注入）----
    // 开关：开后在主会话每轮提交完成后由后台钩子按游标增量提取记忆。
    val memoryAutoExtract: Boolean = false,
    // 提取用模型（空 = 复用当前聊天模型）。
    val memoryExtractModelId: String = "",
    // 提取用预设（默认内置记忆预设 builtin_memory，用户可在预设页自由编辑）。
    val memoryExtractPresetId: String = MEMORY_PRESET_ID,
    val videoProfileId: String = "",
    // 按需挂载的 opt_in 钩子有序列表（元素为 "pluginId:handler" 或 "pluginId"，顺序即执行顺序）。
    val enabledHooks: List<String> = emptyList(),
) {
    companion object {
        // 新建助手从全局种子物化：配置键整体覆盖助手，身份与内容字段原样不动
        fun applyTo(config: SessionConfig, assistant: Assistant): Assistant = assistant.copy(
            modelId = config.chatModelId,
            localTools = config.localTools,
            presetId = config.presetId,
            worldBookEnabled = config.worldBookEnabled,
            worldBookGroupIds = config.worldBookGroupIds,
            regexEnabled = config.regexEnabled,
            regexGroupIds = config.regexGroupIds,
            compressModelId = config.compressModelId,
            compressPrecompact = config.compressPrecompact,
            compressTriggerPercent = config.compressTriggerPercent,
            compressKeepPercent = config.compressKeepPercent,
            compressRatio = config.compressRatio,
            knowledgeBaseId = config.knowledgeBaseId,
            workenvId = config.workenvId,
            imageModelId = config.imageModelId,
            advancedImageProfileId = config.advancedImageProfileId,
            videoProfileId = config.videoProfileId,
            runMode = config.runMode,
            flowId = config.flowId,
            enabledHooks = config.enabledHooks,
        )

        // 创建定型唯一入口：读助手当时值整包合成，只在会话建行时调用一次
        fun of(a: Assistant): SessionConfig = SessionConfig(
            chatModelId = a.modelId,
            localTools = a.localTools,
            presetId = a.presetId,
            worldBookEnabled = a.worldBookEnabled,
            worldBookGroupIds = a.worldBookGroupIds,
            regexEnabled = a.regexEnabled,
            regexGroupIds = a.regexGroupIds,
            compressModelId = a.compressModelId,
            compressPrecompact = a.compressPrecompact,
            compressTriggerPercent = a.compressTriggerPercent,
            compressKeepPercent = a.compressKeepPercent,
            compressRatio = a.compressRatio,
            knowledgeBaseId = a.knowledgeBaseId,
            workenvId = a.workenvId,
            imageModelId = a.imageModelId,
            advancedImageProfileId = a.advancedImageProfileId,
            videoProfileId = a.videoProfileId,
            runMode = a.runMode,
            flowId = a.flowId,
            enabledHooks = a.enabledHooks,
        )
    }
}

fun List<String>.toggleGroupBinding(id: String, keepLast: Boolean = false): List<String> = when {
    keepLast && singleOrNull() == id -> this
    id in this -> this - id
    else -> this + id
}

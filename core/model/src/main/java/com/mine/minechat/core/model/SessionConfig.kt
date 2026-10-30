package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

/**
 * 会话配置快照：助手 = 类，会话 = 实例。
 *
 * **创建瞬间定型**：会话首次落库时由 [of] 读当时助手值整包合成并冻结，此后助手怎么改都不回溯本会话；
 * 组装只读本快照，不层层回溯助手 / 全局。
 *
 * 键清单 = 可会话化的助手配置：注入模式 / 思考 / 本地工具与 MCP 勾组 / 绑定四件 / 压缩四件 /
 * 知识库 / 工作环境 / 生图模型。身份与内容字段（名称 / 头像 / 系统提示 / 角色卡 / 采样）不入；
 * `modelId` 也不在此（保留 `session.model_id` 独立列）。
 *
 * 死引用：快照里的 id 指向已删行 = 消费方按「未绑定」处理，不炸、不静默换默认。
 */
@Serializable
data class SessionConfig(
    /** 注入模式（路线唯一权威）；本会话冻结值。 */
    val promptMode: PromptMode = PromptMode.DEFAULT,
    /** 思考档位（三协议整包；键缺 = 该协议未配置 ⇒ 请求侧回退协议默认）。 */
    val thinking: Map<ProviderType, ThinkingConfig> = emptyMap(),
    /** 采样双件（`null` = 关闭 = 该键不进请求体）。会话私有，创建瞬间从助手冻结；预设自带采样在场时预设优先。 */
    val temperature: Float? = null,
    val topP: Float? = null,
    /** 本地工具勾组 / MCP server 勾选。 */
    val localTools: List<String> = emptyList(),
    val enabledMcpTools: List<String> = emptyList(),
    // ---- 绑定四件（预设 + 世界书 + 正则） ----
    val presetId: String = "",
    val worldBookEnabled: Boolean = true,
    val referencedWorldBookIds: List<String> = emptyList(),
    val regexEnabled: Boolean = true,
    val referencedRegexScriptIds: List<String> = emptyList(),
    // ---- 压缩四件（快照后互不相扰） ----
    val compressModelId: String = "",
    val compressTriggerPercent: Int = COMPRESS_TRIGGER_PERCENT_OFF,
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    /** **压缩比**：`折叠区 ÷ 本值 = 摘要目标`。 */
    val compressRatio: Int = DEFAULT_COMPRESS_RATIO,
    // ---- 其余软引用（死引用读时过滤：查不到 = 该功能按未绑定处理） ----
    val knowledgeBaseId: String = "",
    val workenvId: String = "",
    val imageModelId: String = "",
    /**
     * 全局默认聊天模型：只在 GLOBAL 种子里有语义——新建助手物化时带进 `assistant.modelId`。
     * 助手 / 会话快照不消费本键（不入 applyTo / of）。空串 = 未设。
     */
    val chatModelId: String = "",
) {
    companion object {
        /**
         * 新建助手从全局种子物化：把一份快照叠到助手身份壳上——配置键整体覆盖，
         * 身份与内容字段（名称 / 头像 / 系统提示 / 角色卡 / 背景 / modelId）原样不动。
         */
        fun applyTo(config: SessionConfig, assistant: Assistant): Assistant = assistant.copy(
            promptMode = config.promptMode,
            thinking = config.thinking,
            temperature = config.temperature,
            topP = config.topP,
            localTools = config.localTools,
            enabledMcpTools = config.enabledMcpTools,
            presetId = config.presetId,
            worldBookEnabled = config.worldBookEnabled,
            referencedWorldBookIds = config.referencedWorldBookIds,
            regexEnabled = config.regexEnabled,
            referencedRegexScriptIds = config.referencedRegexScriptIds,
            compressModelId = config.compressModelId,
            compressTriggerPercent = config.compressTriggerPercent,
            compressKeepPercent = config.compressKeepPercent,
            compressRatio = config.compressRatio,
            knowledgeBaseId = config.knowledgeBaseId,
            workenvId = config.workenvId,
            imageModelId = config.imageModelId,
        )

        /** **创建定型唯一入口**：读助手当时值整包合成，只在会话建行时调用一次，此后与本助手再无关联。 */
        fun of(a: Assistant): SessionConfig = SessionConfig(
            promptMode = a.promptMode,
            thinking = a.thinking,
            temperature = a.temperature,
            topP = a.topP,
            localTools = a.localTools,
            enabledMcpTools = a.enabledMcpTools,
            presetId = a.presetId,
            worldBookEnabled = a.worldBookEnabled,
            referencedWorldBookIds = a.referencedWorldBookIds,
            regexEnabled = a.regexEnabled,
            referencedRegexScriptIds = a.referencedRegexScriptIds,
            compressModelId = a.compressModelId,
            compressTriggerPercent = a.compressTriggerPercent,
            compressKeepPercent = a.compressKeepPercent,
            compressRatio = a.compressRatio,
            knowledgeBaseId = a.knowledgeBaseId,
            workenvId = a.workenvId,
            imageModelId = a.imageModelId,
        )
    }
}
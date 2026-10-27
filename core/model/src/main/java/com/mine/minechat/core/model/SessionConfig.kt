package com.mine.minechat.core.model

import kotlinx.serialization.Serializable

/**
 * 会话配置快照（#47：助手 = 类，会话 = 实例；方案 → design/功能/会话配置快照化/方案.md）。
 *
 * **创建瞬间定型**（D1）：会话首次落库那一刻由 [of] 读**当时助手值**整包合成并冻结——此后助手怎么改
 * 都不回溯本会话；**生成零引用链**（D2）：组装只读本快照，不层层回溯助手/全局。
 *
 * 键清单 = 助手配置的全部（D4）：注入模式 / 思考（三协议整包）/ 本地工具与 MCP 勾组 / 绑定四件
 * （preset + 世界书开关与引用 / 正则开关与引用）/ 压缩四件 / 知识库 / 工作环境 / 生图模型。
 * **身份字段不入**（头像/名称/系统提示/角色卡/采样参数 = 助手自有，助手页改永远写助手、全体可见）；
 * **modelId 也不在此**（保留 `session.model_id` 独立列，语义 = 创建时拷贝非空）。
 *
 * 死引用（D6）：快照里的 id 指向已删行 = 消费方按「未绑定」处理，不炸、不静默换默认。
 */
@Serializable
data class SessionConfig(
    /** 注入模式（路线唯一权威 → st-boundary.md §1 第 5 条；本会话冻结值）。 */
    val promptMode: PromptMode = PromptMode.DEFAULT,
    /** 思考档位（三协议整包；键缺 = 该协议未配置 ⇒ 请求侧回退协议默认）。 */
    val thinking: Map<ProviderType, ThinkingConfig> = emptyMap(),
    /**
     * 采样双件（`null` = 关闭 = 该键不进请求体）。**会话私有**（2026-10-26 拍板）：
     * 创建瞬间从助手冻结，此后助手页改采样不回溯本会话；预设自带采样在场时预设优先（ST 语义不变）。
     * 采样随会话走，是因为它和「思考档位」一样属于**本会话怎么说话**，不是角色的身份。
     */
    val temperature: Float? = null,
    val topP: Float? = null,
    /** 本地工具勾组 / MCP server 勾选。 */
    val localTools: List<String> = emptyList(),
    val enabledMcpTools: List<String> = emptyList(),
    // ---- 绑定四件（预设 + 世界书 + 正则；A3：会话级换预设即改本键） ----
    val presetId: String = "",
    val worldBookEnabled: Boolean = true,
    val referencedWorldBookIds: List<String> = emptyList(),
    val regexEnabled: Boolean = true,
    val referencedRegexScriptIds: List<String> = emptyList(),
    // ---- 压缩四件（生效值口径同助手级，快照后互不相扰） ----
    val compressModelId: String = "",
    val compressTriggerPercent: Int = COMPRESS_TRIGGER_PERCENT_OFF,
    val compressKeepPercent: Int = DEFAULT_COMPRESS_KEEP_PERCENT,
    val compressTargetTokens: Int = DEFAULT_COMPRESS_TARGET_TOKENS,
    // ---- 其余软引用（死引用读时过滤：查不到 = 该功能按未绑定处理） ----
    val knowledgeBaseId: String = "",
    val workenvId: String = "",
    val imageModelId: String = "",
    /**
     * **全局默认聊天模型（2026-10-27 全局配置页「模型选择」分区接入）**：只在 GLOBAL 种子里有语义
     * ——新建助手物化时带进 `assistant.modelId`（见 `AssistantRepositoryImpl` 种子块）；助手/会话快照
     * **不消费本键**（聊天模型身份仍走 `assistant.modelId` / `session.model_id`，不入 applyTo/of）。
     * 空串 = 未设，新建助手保持现有行为（不指定）。
     */
    val chatModelId: String = "",
) {
    companion object {
        /**
         * **新建助手从全局种子物化**（2026-10-26 v43）：把一份快照叠到助手身份壳上——
         * 18 个配置键整体覆盖，身份/内容字段（名称/头像/系统提示/角色卡/背景/modelId）原样不动。
         * 全局种子就是 `scope = GLOBAL` 那一行的 `SessionConfig`。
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
            compressTargetTokens = config.compressTargetTokens,
            knowledgeBaseId = config.knowledgeBaseId,
            workenvId = config.workenvId,
            imageModelId = config.imageModelId,
        )

        /**
         * **创建定型唯一入口**（D1）：读助手当时值整包合成。只在会话建行（首条消息落库 / 子代理建行）
         * 时调用一次；此后与本助手再无关联。挂接见 `SessionSnapshotter`（B2）。
         */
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
            compressTargetTokens = a.compressTargetTokens,
            knowledgeBaseId = a.knowledgeBaseId,
            workenvId = a.workenvId,
            imageModelId = a.imageModelId,
        )
    }
}

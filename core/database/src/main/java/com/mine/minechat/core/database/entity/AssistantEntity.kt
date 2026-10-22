package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 助手（角色/人设）实体，表 `assistant`。
 * 对齐 domain `Assistant`；`model_id` 为软引用（无 FK），存字符串、可指向尚未添加的模型。
 * **删模型时清引用**（2026-09-29 起）：删模型 / 删提供商（模型级联）后在**同一事务**里调
 * `AssistantDao.clearOrphanModelRefs()` 把指不到行的 `model_id` / `compress_model_id` / `image_model_id`
 * 写回「未配置」——软引用指的是「可指向尚未添加的模型」（先填 id 后建模型），**不是**「可以永久悬空」。
 * 角色卡字段平铺成列（列表字段存 JSON 字符串，同 local_tools 先例）；`name` 即角色名（同源不重复存）。
 */
@Entity(tableName = "assistant")
data class AssistantEntity(
    @PrimaryKey val id: String,
    val name: String,
    val avatar: String,
    @ColumnInfo(name = "system_prompt") val systemPrompt: String,
    @ColumnInfo(name = "model_id") val modelId: String?,
    // ---- 角色卡：基础六项（name 即角色名） ----
    val description: String = "",
    val personality: String = "",
    val scenario: String = "",
    @ColumnInfo(name = "first_message") val firstMessage: String = "",
    @ColumnInfo(name = "mes_examples") val mesExamples: String = "",
    // ---- 角色卡：扩展项（列表存 JSON 字符串） ----
    val nickname: String = "",
    @ColumnInfo(name = "group_only_greetings") val groupOnlyGreetings: String = "[]",
    @ColumnInfo(name = "alternate_greetings") val alternateGreetings: String = "[]",
    // ---- 角色卡：系统指令 ----
    @ColumnInfo(name = "main_prompt_override") val mainPromptOverride: String = "",
    @ColumnInfo(name = "post_history_instructions") val postHistoryInstructions: String = "",
    // ---- 角色卡：附加信息 ----
    @ColumnInfo(name = "creator_notes") val creatorNotes: String = "",
    val creator: String = "",
    @ColumnInfo(name = "character_version") val characterVersion: String = "",
    val source: String = "",
    @ColumnInfo(name = "card_tags") val cardTags: String = "[]",
    // ---- 其余 ----
    val background: String = "",
    @ColumnInfo(name = "use_gradient_background") val useGradientBackground: Boolean = false,
    @ColumnInfo(name = "background_opacity") val backgroundOpacity: Float = 1.0f,
    @ColumnInfo(name = "stream_output") val streamOutput: Boolean = true,
    @ColumnInfo(name = "temperature") val temperature: Float? = null,
    @ColumnInfo(name = "top_p") val topP: Float? = null,
    /**
     * 助手级「思考」配置，**按 API 协议各一列**（ThinkingConfig 整包 JSON 字符串；空串 = 该协议未配置，
     * 请求时回退该协议默认，随默认演进）。列形状对齐 `provider` 的 base_url / path 六列先例：
     * 协议集编译期钉死在映射层（改枚举名 = 编译报错，不会像 JSON 键那样静默丢数据），单列坏值只影响该协议。
     *
     * ⚠ 2026-10-13 由单列 `thinking_config` 拆出（原单列装不下三协议互不兼容的模板）——schema v28 清库重建。
     */
    @ColumnInfo(name = "thinking_config_openai") val thinkingConfigOpenai: String = "",
    @ColumnInfo(name = "thinking_config_google") val thinkingConfigGoogle: String = "",
    @ColumnInfo(name = "thinking_config_claude") val thinkingConfigClaude: String = "",
    @ColumnInfo(name = "local_tools") val localTools: String = "",
    @ColumnInfo(name = "enabled_mcp_tools") val enabledMcpTools: String = "",
    /** 绑定的知识库 id（软引用，无 FK——库在独立桶 knowledge.db；空串 = 未绑定）。 */
    @ColumnInfo(name = "knowledge_base_id") val knowledgeBaseId: String = "",
    /** 绑定的工作环境 id（软引用，无 FK——工作区存储是文件系统即真相；空串 = 未绑定；不声明 defaultValue 照上行先例）。 */
    @ColumnInfo(name = "workenv_id") val workenvId: String = "",
    /** 绑定的生图模型 id（软引用，无 FK；空串 = 未绑定；删模型由 clearOrphanModelRefs 主动清空；不声明 defaultValue 照上行先例）。 */
    @ColumnInfo(name = "image_model_id") val imageModelId: String = "",
    // ---- 自动压缩（详见 design/功能/自动压缩/方案.md §3.1/§3.2） ----
    /** 压缩用的模型 id（软引用，无 FK；空串 = 未配置 ⇒ 压缩不可用）。取值经 `TaskModelResolver`，勿直读。 */
    @ColumnInfo(name = "compress_model_id") val compressModelId: String = "",
    /**
     * 自动压缩触发比例：窗口内已用 token 越过「分母 × 本值%」才动作一次。**0 = 关闭自动**——
     * 须等于 `core:model` 的 `COMPRESS_TRIGGER_PERCENT_OFF`；`MIGRATION_22_23` 的 `DEFAULT 0` 也必须与之一致。
     * ⚠ 本列**声明了 `defaultValue`** ⇒ Room schema 校验会真比较库侧默认值（与 compress_target_tokens 的注释契约不同）。
     */
    @ColumnInfo(name = "compress_trigger_percent", defaultValue = "0") val compressTriggerPercent: Int = 0,
    /**
     * 压完保留**窗口的百分之几**作为原文（token 预算；分母 = 聊天模型窗口）。默认 30 ——
     * 须等于 `core:model` 的 `DEFAULT_COMPRESS_KEEP_PERCENT`，`MIGRATION_22_23` 的 `DEFAULT 30` 必须与之一致
     * （本模块不依赖 core:model，故写死字面量；钉住这条一致性的是 `MigrationDataTest`）。
     */
    @ColumnInfo(name = "compress_keep_percent", defaultValue = "30") val compressKeepPercent: Int = 30,
    /**
     * 摘要目标 token（提示词 `{{target_tokens}}`，兼作门禁④的加数）。默认 1000 ——
     * `MIGRATION_20_21` 的 `DEFAULT` 必须与之一致，且须等于 `core:model` 的 `DEFAULT_COMPRESS_TARGET_TOKENS`
     * （本模块不依赖 core:model，故写死字面量；唯一钉住这条一致性的地方是 `MigrationDataTest`）。
     */
    @ColumnInfo(name = "compress_target_tokens") val compressTargetTokens: Int = 1000,
    // ---- ST 组装管线绑定（详见 design/功能/ST组装管线/方案.md §3） ----
    /**
     * 助手级注入模式（路线唯一权威，铁律 → st-boundary.md §1 第 5 条）。默认 SIMPLE ——
     * 须等于 `core:model` 的 `PromptMode.DEFAULT`；⚠ 本列**声明了 `defaultValue`** ⇒ Room schema
     * 校验会真比较库侧默认值（同 compress_trigger_percent 契约；本模块不依赖 core:model，故写死字面量，
     * 钉住一致性的是 core:repository 的 PromptModeRoundTripTest）。SIMPLE = 永久默认 = 保险丝，禁改。
     */
    @ColumnInfo(name = "prompt_mode", defaultValue = "SIMPLE") val promptMode: String = "SIMPLE",
    /** 绑定的预设 id（软引用，无 FK；null/悬空 = PRESET 模式下回落内置默认预设，SIMPLE 模式不消费）。 */
    @ColumnInfo(name = "preset_id") val presetId: String? = null,
    /** 助手级世界书总开关（管整坨私有世界书；引用的全局书另由各自 enabled 决定）。 */
    @ColumnInfo(name = "world_book_enabled") val worldBookEnabled: Boolean = true,
    /** 助手级正则总开关（管整坨助手私有正则）。 */
    @ColumnInfo(name = "regex_enabled") val regexEnabled: Boolean = true,
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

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
    // ---- 配置区（16+2 键）已于 2026-10-26（v42）**迁出本表** ----
    // 迁出键：temperature / top_p / thinking_config_{openai,google,claude} / local_tools / enabled_mcp_tools /
    // knowledge_base_id / workenv_id / image_model_id / compress_{model_id,trigger_percent,keep_percent,target_tokens} /
    // prompt_mode / preset_id / world_book_enabled / regex_enabled
    // ⇒ 现住 `config_snapshot` 表（`scope = 'ASSISTANT'`, `owner_id = 本助手 id`, payload = SessionConfig 整包 JSON）。
    // 领域侧 `Assistant` 的这 18 个字段保留为**投影**，由 `AssistantRepositoryImpl` 读助手时填回（调用方零改动）。
    // 身份/内容（name/avatar/systemPrompt/角色卡 16 项/background 三件/modelId）仍在本表 —— 它们是「角色是谁」，不是「怎么跑」。
    // 两个引用 id 列表仍在连接表（assistant_world_book / assistant_regex_script），不进 payload（单一真相）。
    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

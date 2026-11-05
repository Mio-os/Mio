package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// 助手（角色/人设）实体，表 `assistant`：存「角色是谁」（身份/角色卡/背景），「怎么跑」的配置住 config_snapshot。
// model_id 为软引用（无 FK），删模型后须同事务调 AssistantDao.clearOrphanModelRefs() 清悬空引用。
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

    @ColumnInfo(name = "sort_order") val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = 0L,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)

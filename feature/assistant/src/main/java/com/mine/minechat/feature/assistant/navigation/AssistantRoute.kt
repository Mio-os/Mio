package com.mine.minechat.feature.assistant.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** 助手列表页 */
@Serializable
data object AssistantRoute : NavKey

/** 助手详情中枢页；assistantId 为 null 表示新建（进入时自动落库一条空助手），否则编辑指定 id 的助手 */
@Serializable
data class AssistantDetailRoute(val assistantId: String? = null) : NavKey

/** 模型配置子页：聊天模型 / 温度 / Top-p / 思考 / 流式输出 */
@Serializable
data class AssistantModelConfigRoute(val assistantId: String) : NavKey

/** 思考子页：请求体模板 + 推理强度档位映射 + 档位滑条 + 片段预览（每助手一份，即时落库） */
@Serializable
data class AssistantThinkingRoute(val assistantId: String) : NavKey

/** 助手设定子页：头像（真实图片）/ 背景（渐变 / 背景图 / 遮罩透明度） */
@Serializable
data class AssistantSettingsRoute(val assistantId: String) : NavKey

/** Tavern 绑定子页：全局预设 / 世界书 / 正则 1:1:1 绑定（选中即换绑、弹层内可清除） */
@Serializable
data class AssistantTavernBindingRoute(val assistantId: String) : NavKey

/** 系统提示词子页（提示工程·简单路线）：单一系统提示词框 */
@Serializable
data class AssistantSystemPromptRoute(val assistantId: String) : NavKey

/** 角色卡子页（提示工程·角色卡路线）：名称 / 描述 / 开场白 + 各子页入口 + 导入 */
@Serializable
data class AssistantPromptRoute(val assistantId: String) : NavKey

/** 备用开场白子页 */
@Serializable
data class AssistantAltGreetingsRoute(val assistantId: String) : NavKey

/** 角色卡·扩展字段子页：昵称 / 群聊开场白 */
@Serializable
data class AssistantCardExtensionsRoute(val assistantId: String) : NavKey

/** 角色卡·系统指令子页：Main Prompt 覆盖 / 后置指令 */
@Serializable
data class AssistantCardSystemRoute(val assistantId: String) : NavKey

/** 角色卡·附加信息子页：版本 / 作者 / 来源 / 备注 / 标签 */
@Serializable
data class AssistantCardMetaRoute(val assistantId: String) : NavKey

// ── 共享元素转场 key：同一助手在转场两端用同一 key 才能配对飞行 ──

/** 头像 key：列表 → 详情 → 设定三页的 AvatarCircle 整元素飞行（sharedElementTransition） */
internal fun assistantAvatarSharedKey(assistantId: String): String = "assistant-avatar-$assistantId"

/** 名称 key：列表 → 详情两页的名称文字边界飞行（两端样式不同，sharedBoundsTransition） */
internal fun assistantNameSharedKey(assistantId: String): String = "assistant-name-$assistantId"

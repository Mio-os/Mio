package com.mine.mio.core.model

import kotlinx.serialization.Serializable

// 模型类型：类型是「能力」而非「服务」，同一 provider 下可并存多行
enum class ModelType { CHAT, EMBEDDING, IMAGE, RERANK, TTS, ASR }

// 未手填上下文窗口（contextTokens == 0）时的消费侧默认窗口（统一对齐 Rust/桌面端 162K）；
// 一旦模型手填了正数 contextTokens，直接按用户真实配置生效，绝不硬编码截断。
const val DEFAULT_CONTEXT_TOKENS = 162_000

// 输入 / 输出模态。AUDIO = 语音（TTS 输出 / ASR 输入）
enum class Modality { TEXT, IMAGE, AUDIO }

// 模型信息：所属提供商 + 类型/模态；id = 主键身份，wireId = 请求用模型名（绝不当身份），providerId = 归属提供商主键
@Serializable
data class ModelInfo(
    val id: String = "",
    val wireId: String,
    val name: String,
    val providerId: String,
    val providerName: String = "",
    val type: ModelType = ModelType.CHAT,
    val inputModalities: Set<Modality> = setOf(Modality.TEXT),
    val outputModalities: Set<Modality> = setOf(Modality.TEXT),
    // 模型级上下文窗口（token）；0 = 未手填 ⇒ 消费侧按 DEFAULT_CONTEXT_TOKENS 生效
    val contextTokens: Int = 0,
    // 模型级采样（null = 使用协议或服务默认值），随模型实时读取
    val temperature: Float? = null,
    val topP: Float? = null,
    // 模型级思考配置；null = 跟随所属提供商类型的默认，改动对所有会话实时生效（不进会话快照）
    val thinking: ThinkingConfig? = null,
    // 能力私有参数 JSON（含聊天视频输入的端点级设置；空串 = 无）；禁止放任何密钥
    val capabilityConfig: String = "",
    val maxOutputTokens: Int? = null,
) {
    // 显示名唯一口径：name 空白回落 wireId；全项目模型名解析只准用本属性
    val displayName: String get() = name.takeIf { it.isNotBlank() } ?: wireId
}

// 聊天侧可选模型清单：只留 CHAT 类型；仅用于「可挑选清单」，名字解析仍用全量清单
fun List<ModelInfo>.chatSelectable(): List<ModelInfo> = filter { it.type == ModelType.CHAT }

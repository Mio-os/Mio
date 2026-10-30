package com.mine.minechat.core.domain.voice

import com.mine.minechat.core.model.Provider
import com.mine.minechat.core.model.ProviderType
import com.mine.minechat.core.model.VoiceProfile

/**
 * [VoiceProfile] → [Provider] 的投影（**只用于传给 core:network，不落库、不注册**）。
 *
 * ## 为什么要投影
 *
 * `TtsRepository` / `AsrRepository` 的签名取 `Provider`（core:network 的既有形状，
 * 那里有 `Endpoint` / `Auth` / `HttpFailure` 三件在用）。语音配置是独立实体，
 * 但它的 `baseUrl` / `apiKey` 形状与 Provider 恰好一致，故投影一次即可复用整条网络层。
 *
 * ## 三条约束
 *
 * 1. `type` 恒 [ProviderType.OpenAI]——语音只走 OpenAI 兼容协议，没有 Claude/Gemini 分支；
 * 2. `path` 用 `effectivePath`（配置优先、按方向默认兜底），**不是** Provider 的 `defaultPath`
 *    （那是 `/chat/completions`，拿它打语音端点会 404）；
 * 3. 这是**临时对象**：不写库、不进 `ProviderRepository`，只活在一次调用里。
 *    否则语音配置会与聊天提供商表互相污染。
 */
internal fun VoiceProfile.asProvider(): Provider = Provider(
    id = id,
    name = displayName,
    type = ProviderType.OpenAI,
    baseUrl = effectiveBaseUrl,
    apiKey = apiKey,
    path = effectivePath,
)

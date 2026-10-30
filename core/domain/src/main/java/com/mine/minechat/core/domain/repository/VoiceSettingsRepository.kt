package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.flow.Flow

/**
 * 语音配置仓库（TTS / ASR 的运行配置，实现在 core:repository，委托 core:datastore）。
 *
 * 只存「用哪个提供商 / 哪个模型 / 哪个音色 / 分段上限」，**不存端点与密钥**——
 * 那些从被引用的 [com.mine.minechat.core.model.Provider] 取（见 VoiceSettings KDoc 的原因）。
 */
interface VoiceSettingsRepository {

    /** 配置流（首帧即发，缺键回落模型默认值）。 */
    val settings: Flow<VoiceSettings>

    suspend fun setTtsProvider(providerId: String)
    suspend fun setTtsModel(model: String)
    suspend fun setTtsVoice(voice: String)
    suspend fun setTtsFormat(format: String)

    /** 单段字符上限；实现层负责夹到合法区间（见 datastore 的 KDoc）。 */
    suspend fun setTtsMaxChars(raw: Int)

    suspend fun setAsrProvider(providerId: String)
    suspend fun setAsrModel(model: String)
}

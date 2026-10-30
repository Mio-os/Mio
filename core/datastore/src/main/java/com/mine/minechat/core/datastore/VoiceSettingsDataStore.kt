package com.mine.minechat.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mine.minechat.core.model.VoiceSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// name 决定落地文件：<filesDir>/datastore/voice_settings.preferences_pb
private val Context.voiceSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "voice_settings")

/**
 * 语音配置的 DataStore 底层读写。
 *
 * **为什么独立一个 DataStore 文件而不是塞进 settings**：settings 那份是「个性化外观/偏好」，
 * 而这里是「需要密钥引用的服务配置」——生命周期与加载时机不同（语音配置只在真的要用语音时读，
 * 不该在首帧主题快照链上多一次反序列化）。
 *
 * **为什么不进主库**：按 docs-rules 存储五档判据，这是**键值设置**，不是结构化真相；
 * 且只有三五个键，进 Room 要多一次 schema 变更 + 清库，收益为零。
 *
 * 只经 `VoiceSettingsRepositoryImpl` 调用，不直接暴露给 app。
 */
class VoiceSettingsDataStore(private val context: Context) {

    private val keyTtsProvider = stringPreferencesKey("tts_provider_id")
    private val keyTtsModel = stringPreferencesKey("tts_model")
    private val keyTtsVoice = stringPreferencesKey("tts_voice")
    private val keyTtsFormat = stringPreferencesKey("tts_format")
    private val keyTtsMaxChars = intPreferencesKey("tts_max_chars_per_segment")
    private val keyAsrProvider = stringPreferencesKey("asr_provider_id")
    private val keyAsrModel = stringPreferencesKey("asr_model")

    val settings: Flow<VoiceSettings> = context.voiceSettingsDataStore.data.map { prefs ->
        // 逐键带默认值：旧版本写过的文件缺新键时不能炸，缺什么就用模型里的默认
        VoiceSettings(
            ttsProviderId = prefs[keyTtsProvider] ?: "",
            ttsModel = prefs[keyTtsModel] ?: "",
            ttsVoice = prefs[keyTtsVoice] ?: "",
            ttsFormat = prefs[keyTtsFormat] ?: VoiceSettings.DEFAULT_FORMAT,
            ttsMaxCharsPerSegment = prefs[keyTtsMaxChars] ?: VoiceSettings.DEFAULT_MAX_CHARS_PER_SEGMENT,
            asrProviderId = prefs[keyAsrProvider] ?: "",
            asrModel = prefs[keyAsrModel] ?: "",
        )
    }

    suspend fun setTtsProvider(providerId: String) {
        context.voiceSettingsDataStore.edit { it[keyTtsProvider] = providerId }
    }

    suspend fun setTtsModel(model: String) {
        context.voiceSettingsDataStore.edit { it[keyTtsModel] = model }
    }

    suspend fun setTtsVoice(voice: String) {
        context.voiceSettingsDataStore.edit { it[keyTtsVoice] = voice }
    }

    suspend fun setTtsFormat(format: String) {
        context.voiceSettingsDataStore.edit { it[keyTtsFormat] = format }
    }

    /**
     * 设置单段字符上限，**入参被夹到 [VoiceSettings.MIN_CHARS_PER_SEGMENT]..[MAX_CHARS_PER_SEGMENT]**。
     *
     * 在存储边界夹取而不是信任调用方：这个值直接进分段器，配成 0 会导致
     * `require(maxChars > 0)` 抛异常、配成天文数字则等于没分段——两者都不该能落盘。
     */
    suspend fun setTtsMaxChars(raw: Int) {
        val clamped = raw.coerceIn(VoiceSettings.MIN_CHARS_PER_SEGMENT, VoiceSettings.MAX_CHARS_PER_SEGMENT)
        context.voiceSettingsDataStore.edit { it[keyTtsMaxChars] = clamped }
    }

    suspend fun setAsrProvider(providerId: String) {
        context.voiceSettingsDataStore.edit { it[keyAsrProvider] = providerId }
    }

    suspend fun setAsrModel(model: String) {
        context.voiceSettingsDataStore.edit { it[keyAsrModel] = model }
    }
}

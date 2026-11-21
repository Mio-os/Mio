package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

// 语音配置仓库：每条 = provider（连接+密钥）+ model（TTS/ASR），供语音设置页读写
interface VoiceProfilesRepository {
    // 全部语音配置（顺序 = 列表顺序）
    val profiles: Flow<List<VoiceProfile>>

    // 整体覆盖写入
    suspend fun save(profiles: List<VoiceProfile>)

    suspend fun selectVoice(expected: VoiceProfile, voice: GeminiVoice): Boolean {
        val all = profiles.first()
        if (all.none { it.sameVoiceConnection(expected) }) return false
        save(all.map { if (it.id == expected.id) it.copy(voice = voice.id, voiceDisplayName = voice.displayName) else it })
        return true
    }
}

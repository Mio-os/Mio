package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceProfile
import kotlinx.coroutines.flow.Flow

// 语音配置仓库：每条 = provider（连接+密钥）+ model（TTS/ASR），供语音设置页读写
interface VoiceProfilesRepository {
    // 全部语音配置（顺序 = 列表顺序）
    val profiles: Flow<List<VoiceProfile>>

    // 整体覆盖写入
    suspend fun save(profiles: List<VoiceProfile>)
}

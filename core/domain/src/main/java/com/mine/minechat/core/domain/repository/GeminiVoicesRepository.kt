package com.mine.minechat.core.domain.repository

import com.mine.minechat.core.model.VoiceProfile

data class GeminiVoice(val id: String, val displayName: String, val type: String)

interface GeminiVoicesRepository {
    suspend fun list(profile: VoiceProfile): List<GeminiVoice>
    suspend fun replicate(profile: VoiceProfile, name: String, sample: ByteArray, consent: ByteArray): GeminiVoice
}

class VoiceCreationUnconfirmed : IllegalStateException("复刻结果未知，请先获取云端音色并核对")

fun VoiceProfile.sameVoiceConnection(other: VoiceProfile) =
    id == other.id && protocol == other.protocol && effectiveBaseUrl == other.effectiveBaseUrl && apiKey == other.apiKey

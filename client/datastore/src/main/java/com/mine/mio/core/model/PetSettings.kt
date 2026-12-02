package com.mine.mio.core.model

data class PetBinding(val assistantId: String, val sessionId: String?)

enum class PetSize(val ratio: Float) {
    Small(0.22f),
    Medium(0.28f),
    Large(0.36f),
}

data class PetSettings(
    val binding: PetBinding? = null,
    val modelPath: String? = null,
    val size: PetSize = PetSize.Medium,
    val autoRoam: Boolean = true,
    val speech: PetSpeechSettings = PetSpeechSettings(),
    val showInApp: Boolean = true,
    val showOutsideApp: Boolean = false,
) {
    val anyHostEnabled: Boolean get() = showInApp || showOutsideApp
}

data class PetSpeechSettings(val ttsProfileId: String? = null, val autoSpeak: Boolean = false) {
    fun boundProfile(profiles: List<VoiceProfile>): VoiceProfile? =
        profiles.firstOrNull { it.id == ttsProfileId && it.kind == VoiceKind.TTS && it.ready }

    fun automaticProfile(profiles: List<VoiceProfile>): VoiceProfile? = if (autoSpeak) boundProfile(profiles) else null
}

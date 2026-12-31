package com.mine.mio.core.model

const val PET_SIZE_PERCENT_MIN = 20
const val PET_SIZE_PERCENT_MAX = 200
const val PET_SIZE_PERCENT_DEFAULT = 100
const val PET_SIZE_PERCENT_STEP = 5
const val PET_BASE_HEIGHT_RATIO = 0.28f

data class PetBinding(val assistantId: String, val sessionId: String?)

enum class PetSize(val ratio: Float, val percent: Int) {
    Small(0.22f, 80),
    Medium(PET_BASE_HEIGHT_RATIO, PET_SIZE_PERCENT_DEFAULT),
    Large(0.36f, 130),
}

data class PetSettings(
    val binding: PetBinding? = null,
    val modelPath: String? = null,
    val size: PetSize = PetSize.Medium,
    val sizePercent: Int = PET_SIZE_PERCENT_DEFAULT,
    val autoRoam: Boolean = true,
    val speech: PetSpeechSettings = PetSpeechSettings(),
    val showInApp: Boolean = true,
    val showOutsideApp: Boolean = false,
) {
    val anyHostEnabled: Boolean get() = showInApp || showOutsideApp
    val effectiveSizePercent: Int
        get() = sizePercent.coerceIn(PET_SIZE_PERCENT_MIN, PET_SIZE_PERCENT_MAX)
}

data class PetSpeechSettings(val ttsProfileId: String? = null, val autoSpeak: Boolean = false) {
    fun boundProfile(profiles: List<VoiceProfile>): VoiceProfile? =
        profiles.firstOrNull { it.id == ttsProfileId && it.kind == VoiceKind.TTS && it.ready }

    fun automaticProfile(profiles: List<VoiceProfile>): VoiceProfile? = if (autoSpeak) boundProfile(profiles) else null
}

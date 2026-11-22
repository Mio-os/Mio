package com.mine.minechat.feature.pets.settings

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// Preserve the existing key so a restored back stack opens the configuration page.
@Serializable
data class PetSettingsDestination(val focusMissing: Boolean = false) : NavKey

package com.mine.mio.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.*
import com.mine.mio.core.domain.repository.AdvancedImageProfileRepository
import org.koin.compose.koinInject

@Composable
internal fun advancedProfileBinding(id: String, select: (String) -> Unit): CardGroupScope.() -> Unit {
    val repo: AdvancedImageProfileRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().media.advancedImageProfiles
    val profiles by repo.profiles.collectAsStateWithLifecycle(emptyList())
    return rememberConfigurationBindingPicker(ConfigurationBinding.AdvancedImage, id,
        remember(profiles) { profiles.map { OptionPickerItem(it.id, it.name) } }, select)
}

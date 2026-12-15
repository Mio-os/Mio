package com.mine.mio.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.mio.core.designsystem.component.*
import com.mine.mio.core.domain.repository.VideoProfileRepository
import org.koin.compose.koinInject

@Composable
internal fun videoProfileBinding(id: String, select: (String) -> Unit): CardGroupScope.() -> Unit {
    val repo: VideoProfileRepository = koinInject<com.mine.mio.core.domain.api.MioApi>().media.videoProfiles
    val profiles by repo.profiles.collectAsStateWithLifecycle(emptyList())
    return rememberConfigurationBindingPicker(ConfigurationBinding.Video, id,
        remember(profiles) { profiles.map { OptionPickerItem(it.id, it.name) } }, select)
}

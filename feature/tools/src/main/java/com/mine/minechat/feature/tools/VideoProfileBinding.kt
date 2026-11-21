package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.domain.repository.VideoProfileRepository
import org.koin.compose.koinInject

@Composable
internal fun videoProfileBinding(id: String, select: (String) -> Unit): CardGroupScope.() -> Unit {
    val repo: VideoProfileRepository = koinInject()
    val profiles by repo.profiles.collectAsStateWithLifecycle(emptyList())
    return rememberConfigurationBindingPicker(ConfigurationBinding.Video, id,
        remember(profiles) { profiles.map { OptionPickerItem(it.id, it.name) } }, select)
}

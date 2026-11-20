package com.mine.minechat.feature.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mine.minechat.core.designsystem.component.*
import com.mine.minechat.core.domain.repository.AdvancedImageProfileRepository
import org.koin.compose.koinInject

@Composable
internal fun advancedProfileBinding(id: String, select: (String) -> Unit): CardGroupScope.() -> Unit {
    val repo: AdvancedImageProfileRepository = koinInject()
    val profiles by repo.profiles.collectAsStateWithLifecycle(emptyList())
    return rememberConfigurationBindingPicker(ConfigurationBinding.AdvancedImage, id,
        remember(profiles) { profiles.map { OptionPickerItem(it.id, it.name) } }, select)
}

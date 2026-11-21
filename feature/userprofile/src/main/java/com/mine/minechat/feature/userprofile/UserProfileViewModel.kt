package com.mine.minechat.feature.userprofile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.minechat.core.domain.repository.SettingsRepository
import com.mine.minechat.core.model.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// 用户资料页 VM：装载档案流，名称/设定走草稿态，头像即选即落盘，离开时统一 saveIfDirty 冲刷。
// 初始态由镜像快照预填，保证共享元素转场首帧不闪兜底首字母。
class UserProfileViewModel(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(settingsRepository.userProfileSnapshot().let {
        UserProfileUiState(name = it.name, persona = it.persona, avatar = it.avatar)
    })
    val uiState: StateFlow<UserProfileUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.userProfile.collect { profile ->
                _uiState.update { s ->
                    if (s.loaded) {
                        // 已装载：回流只刷头像，不冲掉编辑中的草稿
                        s.copy(avatar = profile.avatar)
                    } else {
                        s.copy(
                            name = profile.name,
                            persona = profile.persona,
                            avatar = profile.avatar,
                            loaded = true,
                        )
                    }
                }
            }
        }
    }

    fun onNameChange(name: String) = _uiState.update { it.copy(name = name, dirty = true) }

    fun onPersonaChange(persona: String) = _uiState.update { it.copy(persona = persona, dirty = true) }

    // 相册选图（已复制到私有目录）→ 立即落盘，state.avatar 经持久化流回流刷新。
    suspend fun onAvatarPicked(path: String) {
        settingsRepository.setProfileAvatar(path)
    }

    // 离开页面前冲刷草稿；空名回退默认「Mine」。
    suspend fun saveIfDirty() {
        val s = _uiState.value
        if (!s.dirty) return
        settingsRepository.setProfileName(s.name.trim().ifEmpty { UserProfile.DEFAULT_USER_NAME })
        settingsRepository.setProfilePersona(s.persona)
        _uiState.update { it.copy(dirty = false) }
    }
}

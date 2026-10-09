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

/**
 * 用户资料页 VM：装载 [SettingsRepository.userProfile]，名称/设定走草稿态，
 * 头像即选即落盘。保存语义对齐世界书详情页——无保存按钮，离开路径统一 [saveIfDirty] 冲刷。
 *
 * 初始态由 `userProfileSnapshot()` 同步镜像快照预填（2026-10-09）：本页头像是头像共享元素的
 * **目标端**之一，飞行体绘制的就是本页冷组合的首帧（转场 overlay 画目标端 entry 图层，见
 * core:datastore ProfileMirror KDoc）⇒ 用空态起步会让整段飞行都飞着兜底首字母「M」。
 * 预填只改首帧值、不改装载语义：[UserProfileUiState.loaded] 仍从 false 起步，首个权威发射
 * 照旧灌满三字段（镜像未写入的装机首启 / 镜像漂移由它纠偏）。
 */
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
                        // 已装载：头像落盘后的回流只刷头像，绝不冲掉编辑中的名称/设定草稿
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

    /** 相册选图（已复制到私有目录的绝对路径）→ 立即落盘，state.avatar 经持久化流回流刷新。 */
    suspend fun onAvatarPicked(path: String) {
        settingsRepository.setProfileAvatar(path)
    }

    /** 离开页面前冲刷草稿（顶栏返回 / 系统返回共用）；空名回退默认「Mine」（承接原改名对话框语义）。 */
    suspend fun saveIfDirty() {
        val s = _uiState.value
        if (!s.dirty) return
        settingsRepository.setProfileName(s.name.trim().ifEmpty { UserProfile.DEFAULT_USER_NAME })
        settingsRepository.setProfilePersona(s.persona)
        _uiState.update { it.copy(dirty = false) }
    }
}

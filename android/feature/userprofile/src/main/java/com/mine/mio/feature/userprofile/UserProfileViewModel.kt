package com.mine.mio.feature.userprofile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mine.mio.core.domain.repository.SettingsRepository
import com.mine.mio.core.model.UserProfile
import com.mine.mio.core.model.log.MineLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    init {
        viewModelScope.launch {
            settingsRepository.userProfile
                .catch { e ->
                    MineLog.w(TAG, "observe user profile failed", e)
                    _errors.tryEmit(formatUserProfileError(e, "加载用户资料失败"))
                }
                .collect { profile ->
                    _uiState.update { s ->
                        if (s.dirty) {
                            // 存在未保存草稿（含首帧抢先输入）：回流只刷头像并标记已装载，不冲掉编辑中的草稿
                            s.copy(avatar = profile.avatar, loaded = true)
                        } else {
                            // 未脏（含首次装载及跨节点切换回流）：同步最新资料，避免旧节点信息残留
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

    fun onNameChange(name: String) = _uiState.update {
        it.copy(name = name, dirty = true, errorMessage = null)
    }

    fun onPersonaChange(persona: String) = _uiState.update {
        it.copy(persona = persona, dirty = true, errorMessage = null)
    }

    // 相册选图（已复制到私有目录）→ 立即落盘，state.avatar 经持久化流回流刷新。
    suspend fun onAvatarPicked(path: String): Boolean = try {
        settingsRepository.setProfileAvatar(path)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MineLog.w(TAG, "set profile avatar failed", e)
        _errors.tryEmit(formatUserProfileError(e, "更新头像失败"))
        false
    }

    // 离开页面前冲刷草稿；空名回退默认「Mine」。
    suspend fun saveIfDirty(): Boolean {
        val s = _uiState.value
        if (!s.dirty) return true
        return try {
            settingsRepository.setProfileName(s.name.trim().ifEmpty { UserProfile.DEFAULT_USER_NAME })
            settingsRepository.setProfilePersona(s.persona)
            _uiState.update { it.copy(dirty = false, errorMessage = null) }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MineLog.w(TAG, "save user profile failed", e)
            val msg = formatUserProfileError(e, "保存用户资料失败")
            _uiState.update { it.copy(errorMessage = msg) }
            _errors.tryEmit(msg)
            false
        }
    }

    private companion object {
        const val TAG = "UserProfileViewModel"
    }
}

internal fun formatUserProfileError(error: Throwable, fallback: String): String {
    val detail = error.message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    return detail.ifEmpty { fallback }
}

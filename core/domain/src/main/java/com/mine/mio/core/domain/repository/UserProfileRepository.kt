package com.mine.mio.core.domain.repository

import com.mine.mio.core.model.UserProfile
import kotlinx.coroutines.flow.Flow

// 节点级用户档案读写端口（昵称 / 头像 / 人设），从本机外观设置拆出以便按 Server 节点热切换。
interface UserProfileRepository {
    val userProfile: Flow<UserProfile>
    fun userProfileSnapshot(): UserProfile
    suspend fun setProfileName(name: String)
    suspend fun setProfileAvatar(avatar: String)
    suspend fun setProfilePersona(persona: String)
}

fun SettingsRepository.asUserProfileRepository(): UserProfileRepository = object : UserProfileRepository {
    override val userProfile: Flow<UserProfile> get() = this@asUserProfileRepository.userProfile
    override fun userProfileSnapshot(): UserProfile = this@asUserProfileRepository.userProfileSnapshot()
    override suspend fun setProfileName(name: String) = this@asUserProfileRepository.setProfileName(name)
    override suspend fun setProfileAvatar(avatar: String) = this@asUserProfileRepository.setProfileAvatar(avatar)
    override suspend fun setProfilePersona(persona: String) = this@asUserProfileRepository.setProfilePersona(persona)
}

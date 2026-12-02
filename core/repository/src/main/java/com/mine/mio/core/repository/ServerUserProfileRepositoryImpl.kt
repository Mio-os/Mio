package com.mine.mio.core.repository

import com.mine.mio.core.database.dao.ServerSettingDao
import com.mine.mio.core.database.entity.ServerSettingEntity
import com.mine.mio.core.domain.repository.UserProfileRepository
import com.mine.mio.core.model.UserProfile
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

// 服务端节点用户档案仓库（落盘 mio.db server_setting，namespace = user_profile，多端共享且零 DataStore 依赖）。
class ServerUserProfileRepositoryImpl(
    private val dao: ServerSettingDao,
    private val imageCleaner: PrivateImageCleaner? = null,
    initialProfile: UserProfile = UserProfile(),
    private val onProfileChanged: (UserProfile) -> Unit = {},
) : UserProfileRepository {

    private val cached = AtomicReference(initialProfile)

    override val userProfile: Flow<UserProfile> = dao.observeNamespace(NAMESPACE)
        .map { rows -> decode(rows) }
        .onEach { profile ->
            cached.set(profile)
            onProfileChanged(profile)
        }

    override fun userProfileSnapshot(): UserProfile = cached.get()

    override suspend fun setProfileName(name: String) {
        val now = System.currentTimeMillis()
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_NAME, name, now))
        updateCache { it.copy(name = name) }
    }

    override suspend fun setProfileAvatar(avatar: String) {
        val oldAvatar = dao.getValue(NAMESPACE, KEY_AVATAR).orEmpty()
        val now = System.currentTimeMillis()
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_AVATAR, avatar, now))
        updateCache { it.copy(avatar = avatar) }
        if (oldAvatar.isNotBlank() && oldAvatar != avatar) {
            imageCleaner?.deleteIfUnreferenced(oldAvatar)
        }
    }

    override suspend fun setProfilePersona(persona: String) {
        val now = System.currentTimeMillis()
        dao.upsert(ServerSettingEntity(NAMESPACE, KEY_PERSONA, persona, now))
        updateCache { it.copy(persona = persona) }
    }

    private fun updateCache(transform: (UserProfile) -> UserProfile) {
        val next = cached.updateAndGet(transform)
        onProfileChanged(next)
    }

    private fun decode(rows: List<ServerSettingEntity>): UserProfile {
        val map = rows.associate { it.key to it.value }
        return UserProfile(
            name = map[KEY_NAME] ?: UserProfile.DEFAULT_USER_NAME,
            avatar = map[KEY_AVATAR].orEmpty(),
            persona = map[KEY_PERSONA].orEmpty(),
        )
    }

    companion object {
        const val NAMESPACE = "user_profile"
        private const val KEY_NAME = "name"
        private const val KEY_AVATAR = "avatar"
        private const val KEY_PERSONA = "persona"
    }
}

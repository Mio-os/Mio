package com.mine.mio.core.datastore

import com.mine.mio.core.model.UserProfile

// 用户档案三键的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照；带内存相等短路，未变更零写盘。
internal class ProfileMirror(private val prefs: SyncMirrorPrefs) {

    @Volatile
    private var synced: UserProfile? = null

    fun write(profile: UserProfile) {
        val current = synced ?: readFromPrefs().also { synced = it }
        if (current == profile) return
        prefs.edit(FILE_NAME) {
            putString(KEY_NAME, profile.name)
            putString(KEY_AVATAR, profile.avatar)
            putString(KEY_PERSONA, profile.persona)
        }
        synced = profile
    }

    fun snapshot(): UserProfile = synced ?: readFromPrefs().also { synced = it }

    private fun readFromPrefs(): UserProfile = UserProfile(
        name = prefs.getString(FILE_NAME, KEY_NAME, null) ?: UserProfile.DEFAULT_USER_NAME,
        avatar = prefs.getString(FILE_NAME, KEY_AVATAR, "") ?: "",
        persona = prefs.getString(FILE_NAME, KEY_PERSONA, "") ?: "",
    )

    private companion object {
        const val FILE_NAME = UI_STARTUP_MIRROR_FILE
        const val KEY_NAME = "profile_name"
        const val KEY_AVATAR = "profile_avatar"
        const val KEY_PERSONA = "profile_persona"
    }
}

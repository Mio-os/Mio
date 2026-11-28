package com.mine.mio.core.datastore

import com.mine.mio.core.model.UserProfile

// 用户档案三键的同步镜像：DataStore 为唯一权威源，Android 端供首帧同步快照
internal class ProfileMirror(private val prefs: SyncMirrorPrefs) {

    fun write(profile: UserProfile) {
        prefs.edit(FILE_NAME) {
            putString(KEY_NAME, profile.name)
            putString(KEY_AVATAR, profile.avatar)
            putString(KEY_PERSONA, profile.persona)
        }
    }

    fun snapshot(): UserProfile = UserProfile(
        name = prefs.getString(FILE_NAME, KEY_NAME, null) ?: UserProfile.DEFAULT_USER_NAME,
        avatar = prefs.getString(FILE_NAME, KEY_AVATAR, "") ?: "",
        persona = prefs.getString(FILE_NAME, KEY_PERSONA, "") ?: "",
    )

    private companion object {
        const val FILE_NAME = "profile_mirror"
        const val KEY_NAME = "name"
        const val KEY_AVATAR = "avatar"
        const val KEY_PERSONA = "persona"
    }
}

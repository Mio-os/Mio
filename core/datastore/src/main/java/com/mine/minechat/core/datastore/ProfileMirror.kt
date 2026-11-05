package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.UserProfile

// 用户档案三键的 SP 镜像：DataStore 为唯一权威源，本镜像供首帧同步快照（头像共享元素转场等场景）
internal class ProfileMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // 随档案流发射写镜像
    fun write(profile: UserProfile) {
        prefs.edit()
            .putString(KEY_NAME, profile.name)
            .putString(KEY_AVATAR, profile.avatar)
            .putString(KEY_PERSONA, profile.persona)
            .apply()
    }

    // 同步快照：镜像未写入时回默认值
    fun snapshot(): UserProfile = UserProfile(
        name = prefs.getString(KEY_NAME, null) ?: UserProfile.DEFAULT_USER_NAME,
        avatar = prefs.getString(KEY_AVATAR, "") ?: "",
        persona = prefs.getString(KEY_PERSONA, "") ?: "",
    )

    private companion object {
        const val FILE_NAME = "profile_mirror"
        const val KEY_NAME = "name"
        const val KEY_AVATAR = "avatar"
        const val KEY_PERSONA = "persona"
    }
}
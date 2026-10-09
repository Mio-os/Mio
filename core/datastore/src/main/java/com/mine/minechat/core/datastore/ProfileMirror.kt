package com.mine.minechat.core.datastore

import android.content.Context
import android.content.SharedPreferences
import com.mine.minechat.core.model.UserProfile

/**
 * 用户档案三键的 SharedPreferences 镜像（模式同 [ThemeMirror] / [StartupMirror]；2026-10-09
 * 头像共享元素「起飞帧闪兜底字母」根治）。
 *
 * **症状**：设置页签用户头（52dp）↔ 资料页大头像（88dp）经 `sharedElementTransition`
 * 整元素飞行时，两个方向的**首帧都是兜底首字母「M」**，之后才换成真头像 = 明显的闪跳。
 *
 * **根因不在转场**（2026-10-09 反编译 `androidx.compose.animation` 核实）：转场 overlay 绘制的是
 * **目标端**那一枚 entry 自己的图层——`SharedElementEntry.drawInOverlay` 画自己的 `getLayer()`，
 * 而 `getShouldRenderAtAll` 首判 `boundsAnimation.target`（目标端恒真、源端在配对成立后退场）；
 * 即**源端那枚已经加载好的头像在飞行期间根本不参与绘制**，飞行体 = 目标端刚出生的 composition。
 * 而目标端两个方向都是**冷组合**且首帧没数据：
 * - 进资料页：VM 新建，`UserProfileUiState()` 空态（name="" ⇒ `ifEmpty { "M" }`、avatar="" ⇒ 回落文字）；
 * - 回设置页：nav3 SinglePane 下 home 早已退出组合，页头 `collectAsStateWithLifecycle`
 *   （initialValue = `UserProfile()` ⇒ name="Mine" ⇒ 首字母「M」）重新从初始值起步。
 * 任一情况下 DataStore（异步文件流）的首个真值都至少晚一帧到达。
 *
 * **修法**：镜像在 [SettingsDataStore.userProfile] 每次发射时同步写入微型 SP 文件，首帧经
 * [snapshot] 同步读出直接做消费方 `initialValue`：第一帧即真路径，兜底字母不再上屏。
 * DataStore 仍是唯一权威源，镜像只是只读缓存——写失败 / 未写入（装机或升级后首启）的最坏结果
 * = 该次上屏闪一帧兜底字母（等同旧行为），无害。
 *
 * ⚠ 本镜像只解决「档案值首帧未到」。目标端**图片本体**仍是 Coil 异步解码，且两端请求尺寸不同
 * （52dp ↔ 88dp）⇒ Coil 记忆缓存键（含 `coil#size`）不同、源端已解码那份对目标端不命中，
 * 冷解码期间飞行体为空底圆（`AsyncImage` 无 placeholder）——这属第二层，见待办。
 */
internal class ProfileMirror(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /** 随档案流发射写镜像：apply() 内存态立即可见，后续 [snapshot] 同步读即最新值。 */
    fun write(profile: UserProfile) {
        prefs.edit()
            .putString(KEY_NAME, profile.name)
            .putString(KEY_AVATAR, profile.avatar)
            .putString(KEY_PERSONA, profile.persona)
            .apply()
    }

    /** 同步快照：镜像未写入（装机/升级后首启）回 [UserProfile] 默认值，等同旧行为；脏数据面与 DataStore 同（空头像读作回落首字符）。 */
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
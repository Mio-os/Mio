package com.mine.minechat.feature.chat.viewstate

import android.content.Context
import com.mine.minechat.feature.chat.message.SavedScroll

// 聊天页视图状态的落盘口：抽屉列表位置 + 消息列表位置，feature 自持 SP（SP 即权威源）。
// 读全同步供首帧组合前使用；写盘走 apply() 不阻塞主线程。
internal class ChatViewStateStore(context: Context) {

    private val prefs = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // ---- 抽屉滚动位置 ----

    fun readDrawerIndex(): Int = prefs.getInt(KEY_DRAWER_INDEX, 0)

    fun readDrawerOffset(): Int = prefs.getInt(KEY_DRAWER_OFFSET, 0)

    // 抽屉位置原子写（index + offset 一次提交）。
    fun writeDrawer(index: Int, offset: Int) {
        prefs.edit()
            .putInt(KEY_DRAWER_INDEX, index)
            .putInt(KEY_DRAWER_OFFSET, offset)
            .apply()
    }

    // ---- 消息列表滚动位置（只记最后所在会话）----

    // 读「最后所在会话 + 其滚动位置」；从未记录过返回 null（用 contains 判存在性，index=-1 是合法值）。
    fun readLastScroll(): Pair<String, SavedScroll>? {
        val sessionId = prefs.getString(KEY_SCROLL_SESSION, null)?.takeIf { it.isNotBlank() } ?: return null
        if (!prefs.contains(KEY_SCROLL_INDEX)) return null
        val scroll = SavedScroll(prefs.getInt(KEY_SCROLL_INDEX, 0), prefs.getInt(KEY_SCROLL_OFFSET, 0))
        return sessionId to scroll
    }

    // 三键单次提交（会话 id + index + offset 恒同源）。
    fun writeLastScroll(sessionId: String, scroll: SavedScroll) {
        prefs.edit()
            .putString(KEY_SCROLL_SESSION, sessionId)
            .putInt(KEY_SCROLL_INDEX, scroll.index)
            .putInt(KEY_SCROLL_OFFSET, scroll.offset)
            .apply()
    }

    private companion object {
        // 独立微型 SP 文件，与其他镜像 SP 互不干扰。
        const val FILE_NAME = "chat_view_state"
        const val KEY_DRAWER_INDEX = "drawer_index"
        const val KEY_DRAWER_OFFSET = "drawer_offset"
        const val KEY_SCROLL_SESSION = "last_session_id"
        const val KEY_SCROLL_INDEX = "last_scroll_index"
        const val KEY_SCROLL_OFFSET = "last_scroll_offset"
    }
}
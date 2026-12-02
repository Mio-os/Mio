package com.mine.mio.feature.chat.viewstate

import android.content.Context
import com.mine.mio.feature.chat.message.SavedBodyBlock
import com.mine.mio.feature.chat.message.SavedScroll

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

    // 读「最后所在会话 + 其滚动位置」；锚键缺失（旧 index 格式）= 无记忆，一次性作废。
    fun readLastScroll(): Pair<String, SavedScroll>? {
        val sessionId = prefs.getString(KEY_SCROLL_SESSION, null)?.takeIf { it.isNotBlank() } ?: return null
        val anchorId = prefs.getString(KEY_SCROLL_ANCHOR, null) ?: return null
        if (!prefs.contains(KEY_SCROLL_OFFSET)) return null
        val block = prefs.getString(KEY_SCROLL_BLOCK, null)?.split(',')?.let { fields ->
            if (fields.size !in 6..7) null else runCatching {
                SavedBodyBlock(
                    fields[0].toInt(), fields[1].toInt(), fields[2].toInt(),
                    fields[3].toInt(), fields[4].toFloat(), fields[5].toFloat(),
                    fields.getOrNull(6)?.toBooleanStrictOrNull(),
                )
            }.getOrNull()
        }
        return sessionId to SavedScroll(
            anchorId, prefs.getInt(KEY_SCROLL_OFFSET, 0), block,
            prefs.getString(KEY_SCROLL_END, null), prefs.getString(KEY_SCROLL_BEFORE, null),
        )
    }

    // 三键单次提交（会话 id + 锚 id + offset 恒同源）。
    fun writeLastScroll(sessionId: String, scroll: SavedScroll) {
        prefs.edit()
            .putString(KEY_SCROLL_SESSION, sessionId)
            .putString(KEY_SCROLL_ANCHOR, scroll.anchorId)
            .putInt(KEY_SCROLL_OFFSET, scroll.offset)
            .putString(KEY_SCROLL_BLOCK, scroll.block?.let {
                listOf(it.part, it.ordinal, it.offset, it.width, it.fontScale, it.density, it.expanded).joinToString(",")
            })
            .putString(KEY_SCROLL_END, scroll.lastVisibleId)
            .putString(KEY_SCROLL_BEFORE, scroll.previousId)
            .apply()
    }

    // ---- 按会话持久化输入草稿（跨会话切换与进程重启可恢复）----

    fun readAllDrafts(): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for ((k, v) in prefs.all) {
            if (k.startsWith(KEY_DRAFT_PREFIX) && v is String && v.isNotBlank()) {
                val sid = k.removePrefix(KEY_DRAFT_PREFIX)
                if (sid.isNotBlank()) result[sid] = v
            }
        }
        return result
    }

    fun writeDraft(sessionId: String, draft: String) {
        if (sessionId.isBlank()) return
        val editor = prefs.edit()
        if (draft.isBlank()) {
            editor.remove(KEY_DRAFT_PREFIX + sessionId)
        } else {
            editor.putString(KEY_DRAFT_PREFIX + sessionId, draft)
        }
        editor.apply()
    }

    fun removeDraft(sessionId: String) {
        if (sessionId.isBlank()) return
        prefs.edit().remove(KEY_DRAFT_PREFIX + sessionId).apply()
    }

    fun clearAllDrafts() {
        val editor = prefs.edit()
        for (k in prefs.all.keys) {
            if (k.startsWith(KEY_DRAFT_PREFIX)) editor.remove(k)
        }
        editor.apply()
    }

    private companion object {
        // 独立微型 SP 文件，与其他镜像 SP 互不干扰。
        const val FILE_NAME = "chat_view_state"
        const val KEY_DRAWER_INDEX = "drawer_index"
        const val KEY_DRAWER_OFFSET = "drawer_offset"
        const val KEY_SCROLL_SESSION = "last_session_id"
        const val KEY_SCROLL_ANCHOR = "last_scroll_anchor"
        const val KEY_SCROLL_OFFSET = "last_scroll_offset"
        const val KEY_SCROLL_BLOCK = "last_scroll_block"
        const val KEY_SCROLL_END = "last_scroll_end"
        const val KEY_SCROLL_BEFORE = "last_scroll_before"
        const val KEY_DRAFT_PREFIX = "draft:"
    }
}
package com.mine.mio.feature.chat.viewstate

import android.content.Context
import android.content.SharedPreferences
import com.mine.mio.core.domain.remote.LOCAL_SERVER_NODE_ID
import com.mine.mio.core.domain.remote.NodeStorageLayout
import java.util.concurrent.ConcurrentHashMap

// 聊天页视图状态的节点隔离落盘口：抽屉列表位置 + 消息列表位置 + 输入草稿。
// 本机节点沿用既有 `chat_view_state`（零升级数据损耗），远端节点按 `nodeId` 物理分桶 `chat_view_state_node_<safeId>`。
internal class ChatViewStateStore(
    private val context: Context,
    private val currentNodeIdProvider: () -> String = { LOCAL_SERVER_NODE_ID },
) {
    private val prefsCache = ConcurrentHashMap<String, SharedPreferences>()

    private fun prefsFor(nodeId: String = currentNodeIdProvider()): SharedPreferences {
        val name = NodeStorageLayout.nodePrefsName(FILE_NAME, nodeId)
        return prefsCache.computeIfAbsent(name) { context.getSharedPreferences(it, Context.MODE_PRIVATE) }
    }

    // 删除远端节点时级联清除其专属视图态 SP（严禁删除本机节点）。
    fun deleteNodeState(nodeId: String) {
        val normalized = NodeStorageLayout.normalizeNodeId(nodeId)
        if (normalized == LOCAL_SERVER_NODE_ID) return
        val name = NodeStorageLayout.nodePrefsName(FILE_NAME, normalized)
        prefsCache.remove(name)?.edit()?.clear()?.apply()
        runCatching { context.deleteSharedPreferences(name) }
    }

    // ---- 抽屉滚动位置 ----

    fun readDrawerIndex(nodeId: String = currentNodeIdProvider()): Int =
        prefsFor(nodeId).getInt(KEY_DRAWER_INDEX, 0)

    fun readDrawerOffset(nodeId: String = currentNodeIdProvider()): Int =
        prefsFor(nodeId).getInt(KEY_DRAWER_OFFSET, 0)

    // 抽屉位置原子写（index + offset 一次提交）。
    fun writeDrawer(index: Int, offset: Int, nodeId: String = currentNodeIdProvider()) {
        prefsFor(nodeId).edit()
            .putInt(KEY_DRAWER_INDEX, index)
            .putInt(KEY_DRAWER_OFFSET, offset)
            .apply()
    }

    // ---- 消息列表滚动位置（只记最后所在会话）----

    fun readLastScroll(nodeId: String = currentNodeIdProvider()): Pair<String, SavedScroll>? {
        val prefs = prefsFor(nodeId)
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

    fun writeLastScroll(sessionId: String, scroll: SavedScroll, nodeId: String = currentNodeIdProvider()) {
        prefsFor(nodeId).edit()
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

    // ---- 按会话持久化输入草稿（按 nodeId 严格隔离，切节点绝不互删）----

    fun readAllDrafts(nodeId: String = currentNodeIdProvider()): Map<String, String> {
        val result = linkedMapOf<String, String>()
        for ((k, v) in prefsFor(nodeId).all) {
            if (k.startsWith(KEY_DRAFT_PREFIX) && v is String && v.isNotBlank()) {
                val sid = k.removePrefix(KEY_DRAFT_PREFIX)
                if (sid.isNotBlank()) result[sid] = v
            }
        }
        return result
    }

    fun writeDraft(sessionId: String, draft: String, nodeId: String = currentNodeIdProvider()) {
        if (sessionId.isBlank()) return
        val editor = prefsFor(nodeId).edit()
        if (draft.isBlank()) {
            editor.remove(KEY_DRAFT_PREFIX + sessionId)
        } else {
            editor.putString(KEY_DRAFT_PREFIX + sessionId, draft)
        }
        editor.apply()
    }

    fun removeDraft(sessionId: String, nodeId: String = currentNodeIdProvider()) {
        if (sessionId.isBlank()) return
        prefsFor(nodeId).edit().remove(KEY_DRAFT_PREFIX + sessionId).apply()
    }

    fun clearAllDrafts(nodeId: String = currentNodeIdProvider()) {
        val prefs = prefsFor(nodeId)
        val editor = prefs.edit()
        for (k in prefs.all.keys) {
            if (k.startsWith(KEY_DRAFT_PREFIX)) editor.remove(k)
        }
        editor.apply()
    }

    // ---- 按节点持久化最后所在工作区（1:1 对齐桌面端 readNodeLastWorkspaceId）----

    fun readLastWorkspaceId(nodeId: String = currentNodeIdProvider()): String =
        prefsFor(nodeId).getString(KEY_LAST_WORKSPACE_ID, "").orEmpty().trim()

    fun writeLastWorkspaceId(workspaceId: String, nodeId: String = currentNodeIdProvider()) {
        val editor = prefsFor(nodeId).edit()
        val clean = workspaceId.trim()
        if (clean.isEmpty()) editor.remove(KEY_LAST_WORKSPACE_ID) else editor.putString(KEY_LAST_WORKSPACE_ID, clean)
        editor.apply()
    }

    private companion object {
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
        const val KEY_LAST_WORKSPACE_ID = "last_workspace_id"
    }
}

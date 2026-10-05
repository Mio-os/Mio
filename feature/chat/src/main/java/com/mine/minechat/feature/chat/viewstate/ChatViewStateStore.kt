package com.mine.minechat.feature.chat.viewstate

import android.content.Context
import com.mine.minechat.feature.chat.message.SavedScroll

/**
 * 聊天页**视图状态**的落盘口（2026-09-25 Phase 3 滚动位置持久化）：抽屉列表位置 + 消息列表位置。
 *
 * **为什么在 feature 自持 SP、不进 `core:datastore`**：`StartupMirror` / `ThemeMirror` 放在 core 是因为
 * 权威源（DataStore）在那儿、镜像必须同模块才能跟写；而这两个位置**没有 DataStore 权威源，SP 本身就是权威**
 * ⇒ 命名守纪律叫 `Store` 不叫 `Mirror`，且 feature 自持持久化已有先例（`feature/logcat/CrashReportStore`）。
 * 故本阶段 **core 模块改动数 = 0**。
 *
 * **两个 key 组**（同一 SP 文件，落盘时机不同）：
 *  - 抽屉：`drawer_index` / `drawer_offset` —— 抽屉一开就写（[com.mine.minechat.feature.chat.ChatDrawerViewModel]
 *    400ms 尾随去抖）；
 *  - 消息列表：`last_session_id` + `last_scroll_index` + `last_scroll_offset` —— **只记「最后所在会话」一条**
 *    （用户裁定 ③ 范围有界），写量恒定；三键**单次 edit 提交**（两次 apply 会崩在中间留下「新会话 + 旧位置」
 *    错配组合，同 `StartupMirror.writeAssistantAndSession` 那条 2026-09-25 教训）。
 *
 * **读全是同步的**（`getInt`/`getString` 直接读内存里的 SP 快照）：调用点都在「首帧组合之前」
 * （`ChatDrawerViewModel` 构造期 / `SavedScrollRegistry` 构造期），照 `ThemeMirror.snapshot` 的「先上屏」手法 ——
 * 异步读意味着首帧拿到默认值、真值回来再跳一次，正是要根治的「被拽回原点」。
 *
 * ⚠ `apply()` 而非 `commit()`：写盘全在热路径（滚动 / 切会话）上，`commit` 会阻塞主线程。
 * 代价 = 进程被 `kill -9` 时最后一笔可能没落盘（`apply` 走 QueuedWork，正常销毁流程有兜底）——可接受。
 */
internal class ChatViewStateStore(context: Context) {

    private val prefs = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    // ---- 抽屉滚动位置 ----

    fun readDrawerIndex(): Int = prefs.getInt(KEY_DRAWER_INDEX, 0)

    fun readDrawerOffset(): Int = prefs.getInt(KEY_DRAWER_OFFSET, 0)

    /** 抽屉位置原子写（index + offset 一次提交，避免只剩一半的中间态）。 */
    fun writeDrawer(index: Int, offset: Int) {
        prefs.edit()
            .putInt(KEY_DRAWER_INDEX, index)
            .putInt(KEY_DRAWER_OFFSET, offset)
            .apply()
    }

    // ---- 消息列表滚动位置（只记最后所在会话）----

    /**
     * 读出「最后所在会话 + 其滚动位置」；**从未记录过 → null**（区别于「记录为贴底」）。
     * 缺 `last_scroll_index` 即视为无记录：[SavedScroll.Bottom] 的 index = -1 是**合法值**，
     * 不能用「index 是否为 0」之类猜，必须用 `contains` 判存在性。
     */
    fun readLastScroll(): Pair<String, SavedScroll>? {
        val sessionId = prefs.getString(KEY_SCROLL_SESSION, null)?.takeIf { it.isNotBlank() } ?: return null
        if (!prefs.contains(KEY_SCROLL_INDEX)) return null
        val scroll = SavedScroll(prefs.getInt(KEY_SCROLL_INDEX, 0), prefs.getInt(KEY_SCROLL_OFFSET, 0))
        return sessionId to scroll
    }

    /** 三键单次提交（会话 id + index + offset 恒同源，见类 KDoc）。 */
    fun writeLastScroll(sessionId: String, scroll: SavedScroll) {
        prefs.edit()
            .putString(KEY_SCROLL_SESSION, sessionId)
            .putInt(KEY_SCROLL_INDEX, scroll.index)
            .putInt(KEY_SCROLL_OFFSET, scroll.offset)
            .apply()
    }

    private companion object {
        /** 独立微型 SP 文件：与 `startup_mirror` / `theme_mirror` 同款（互不干扰、各自整体清除）。 */
        const val FILE_NAME = "chat_view_state"
        const val KEY_DRAWER_INDEX = "drawer_index"
        const val KEY_DRAWER_OFFSET = "drawer_offset"
        const val KEY_SCROLL_SESSION = "last_session_id"
        const val KEY_SCROLL_INDEX = "last_scroll_index"
        const val KEY_SCROLL_OFFSET = "last_scroll_offset"
    }
}
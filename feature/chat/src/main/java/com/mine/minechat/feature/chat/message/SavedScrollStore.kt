package com.mine.minechat.feature.chat.message

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 会话滚动位置的**寄存口**（[MessageList] 的记录 / 恢复唯一读写面）。
 *
 * 只为「换一种存储、函数体一字不改」而存在：原参数是 `MutableMap<String, SavedScroll>`，本阶段改成
 * `SavedScrollStore` 后 `MessageList` 里 `savedScroll[sid] = it`（记录）与 `savedScroll?.get(sid)`（恢复）
 * 两行**逐字不变**——`operator get/set` 与 `MutableMap` 同形。
 *
 * 公开可见性 = 随 [MessageList]（public）参数签名连带要求（同 [SavedScroll] 的注释），消费面仍限 feature:chat 模块内。
 */
interface SavedScrollStore {
    /** 该会话的记忆位置；无记忆 → null（调用方按「无记忆 → 收敛钉底」处理）。 */
    operator fun get(sessionId: String): SavedScroll?

    /** 记录该会话的当前位置（高频：每次布局变化都调，实现方自行去抖）。 */
    operator fun set(sessionId: String, value: SavedScroll)

    /** 会话删除时丢弃其记忆位置（删除用例调用；内存/在飞写一并清掉）。 */
    fun remove(sessionId: String)
}

/**
 * 滚动位置寄存的实现（internal，进程级单例——随 [com.mine.minechat.feature.chat.ChatGenerationHost] 存活）：
 * **内存表全量记 + 磁盘只记最后所在会话**（用户裁定 ③ 范围有界，写量恒定）。
 *
 *  - **内存表**：与旧的 `ChatSessionManager.sessionScrolls` 同域同语义（键 = 会话 id），切会话来回切都命中，
 *    无界（每项只占两个 Int，且加帽 = 切回被拽到底，UX 倒退——同草稿表不该加帽的理由）。
 *  - **磁盘**（经验口 [writeLastScroll] 落盘）：**仅当写入的会话 == [switchTo] 设定的当前会话**才落盘，
 *    且 400ms **尾随去抖**（cancel-and-replace）。去抖而非时间戳节流：节流会把甩动中的末位位置丢掉
 *    （末位正是用户停手处、也是最该记住的那个）。
 *  - **切走即取消在飞写**：落盘语义是「最后**所在**会话」，切走后旧会话的迟到写会把它顶掉。
 *  - **落盘协程跑在宿主 scope**（进程级、不随页面销毁）：进 Home 真换页 / VM 重建都不打断一笔在飞写。
 *  - **新聊天槽位（sid = ""）永不落盘**（`"" != 当前会话`，当前会话为 null 时同样不等）。
 *
 * 冷启动 seed：构造期同步读出「最后所在会话 + 位置」直接放进内存表 —— 必须在**任何组合发生之前**完成，
 * 这样首次 `MessageList` 的 `ScrollCommand.Position` 校验当场命中，而不是首帧读到 null 被钉到底
 * （「重启后阅读位置被拽回原点」正是本次要根治的症状）。
 *
 * 两处依赖以 **lambda 注入**（而非抽一个 `ViewStatePersistence` 接口）：本类只用到磁盘口的两个方法，
 * 接口会带上四个用不到的成员；且 lambda 让去抖/取消/只记当前会话这套策略**纯 JVM 可测**（不必起 Context，
 * 同 [LruMap] 单测先例）。真实落盘口 = [com.mine.minechat.feature.chat.viewstate.ChatViewStateStore]。
 */
internal class SavedScrollRegistry(
    private val readLastScroll: () -> Pair<String, SavedScroll>?,
    private val writeLastScroll: (String, SavedScroll) -> Unit,
    private val scope: CoroutineScope,
    /** 尾随去抖窗口（单测注入短值，免起虚拟时钟）。 */
    private val debounceMillis: Long = WRITE_DEBOUNCE_MS,
) : SavedScrollStore {

    private val memory = mutableMapOf<String, SavedScroll>()

    /** 当前显示会话（唯一落盘判据）；由 [switchTo] 写，null / `""` = 新聊天槽位。 */
    private var currentSessionId: String? = null

    private var pendingWrite: Job? = null

    init {
        readLastScroll()?.let { (sessionId, scroll) -> memory[sessionId] = scroll }
    }

    override fun get(sessionId: String): SavedScroll? = memory[sessionId]

    override fun remove(sessionId: String) {
        memory.remove(sessionId)
        if (sessionId == currentSessionId) {
            pendingWrite?.cancel()
            pendingWrite = null
            currentSessionId = null
        }
    }

    override fun set(sessionId: String, value: SavedScroll) {
        // 同值早退：布局每帧都推同一个位置（含 seed 命中那次），不早退会让去抖被同值发射无限推迟、
        // 永远等不到「停手 400ms」那一刻
        if (memory[sessionId] == value) return
        memory[sessionId] = value
        if (sessionId != currentSessionId) return
        pendingWrite?.cancel()
        pendingWrite = scope.launch {
            delay(debounceMillis)
            writeLastScroll(sessionId, value)
        }
    }

    /** 通知「当前显示会话已变」（[com.mine.minechat.feature.chat.ChatSessionManager] 切壳 / 收养时调用）。 */
    fun switchTo(sessionId: String?) {
        if (sessionId == currentSessionId) return
        pendingWrite?.cancel()
        pendingWrite = null
        currentSessionId = sessionId
    }

    private companion object {
        /** 尾随去抖窗口：甩动中不写、停手 400ms 落一笔（够短到「停下就记住」，够长到一次甩动只写一次）。 */
        const val WRITE_DEBOUNCE_MS = 400L
    }
}
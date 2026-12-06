package com.mine.mio.feature.chat.pipeline

import com.mine.mio.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.mio.core.model.ChatMessagePart
import com.mine.mio.core.model.ChatRole
import com.mine.mio.core.model.RegexScript
// 换肤上下文柄：ChatScreen 一次装配、整树下发，气泡侧只读。
// 含脚本表与其指纹、会话键（null=预览不落盘）及 settle 记账入口（可缓存条目交快照仓落盘）。
class DisplaySkinHandle internal constructor(
    val scripts: List<RegexScript>,
    val scriptsStamp: String,
    val sessionKey: String?,
    private val store: DisplaySkinSnapshotStore,
) {
    private val depthBoundaries: IntArray = computeDepthBoundaries(scripts)

    // 把原始楼层深度折叠到等价规则区间代表值，未跨任何脚本 minDepth/maxDepth 边界时返回同值。
    internal fun canonicalDepth(depth: Int): Int = canonicalDepth(depth, depthBoundaries)
    // settle 记账：fresh = 本次现算的未命中条目。
    internal fun recordSettled(
        messageId: String,
        role: ChatRole,
        depth: Int,
        macroStamp: String,
        parts: List<ChatMessagePart>,
        fresh: List<FreshSkinPart>,
    ) {
        if (sessionKey.isNullOrBlank() || messageId.isBlank() || fresh.isEmpty()) return
        val userRole = role == ChatRole.User
        val entries = fresh.mapNotNull { f ->
            if (!f.cacheable) return@mapNotNull null // D4：时序依赖降级产物不落盘
            when (val product = f.part) {
                is ChatMessagePart.Text -> if (parts.getOrNull(f.index) is ChatMessagePart.Text) {
                    DisplaySkinSnapshotStore.Entry(
                        partIndex = f.index, thinking = false, userRole = userRole, depth = depth,
                        scriptsStamp = scriptsStamp, macroStamp = macroStamp,
                        rawDigest = DisplaySkinFingerprints.contentStamp(
                            (parts[f.index] as ChatMessagePart.Text).content,
                        ),
                        product = product.content,
                    )
                } else null
                is ChatMessagePart.Thinking -> if (parts.getOrNull(f.index) is ChatMessagePart.Thinking) {
                    DisplaySkinSnapshotStore.Entry(
                        partIndex = f.index, thinking = true, userRole = userRole, depth = depth,
                        scriptsStamp = scriptsStamp, macroStamp = macroStamp,
                        rawDigest = DisplaySkinFingerprints.contentStamp(
                            (parts[f.index] as ChatMessagePart.Thinking).content,
                        ),
                        product = product.content,
                    )
                } else null
                else -> null // 非皮肤类 part：恒等映射不落盘（现算 = 零正则早退）
            }
        }
        store.record(sessionKey, messageId, entries)
    }

    override fun equals(other: Any?): Boolean = other is DisplaySkinHandle &&
        scriptsStamp == other.scriptsStamp && sessionKey == other.sessionKey && store === other.store

    override fun hashCode(): Int = (scriptsStamp.hashCode() * 31 + (sessionKey?.hashCode() ?: 0)) * 31 +
        System.identityHashCode(store)
}

// ChatScreen 装配用工厂：脚本表指纹一次算。
internal fun displaySkinHandle(
    scripts: List<RegexScript>,
    sessionKey: String?,
    store: DisplaySkinSnapshotStore,
): DisplaySkinHandle = DisplaySkinHandle(
    scripts = scripts,
    scriptsStamp = DisplaySkinFingerprints.scriptsStamp(scripts),
    sessionKey = sessionKey,
    store = store,
)

package com.mine.minechat.feature.chat.message

import com.mine.minechat.core.domain.prompt.regex.DisplaySkinFingerprints
import com.mine.minechat.core.model.ChatMessagePart
import com.mine.minechat.core.model.ChatRole
import com.mine.minechat.core.model.RegexScript
/**
 * 换肤上下文柄（design/功能/显示换肤快照/方案.md §3.5）：ChatScreen 一次装配、整树下发
 * （替代原 `displayScripts` 列表穿线——列表只是柄的一个字段），气泡侧只读。
 *
 * - [scripts]/[scriptsStamp]：脚本表 + 其全值指纹（[DisplaySkinFingerprints.scriptsStamp]，
 *   ChatScreen `remember(scripts)` 一次算就整树复用）；指纹入 L2 键与磁盘条目；
 * - [sessionKey]：新聊天虚拟期用合成键 newchat（2026-10-14 治A——开场白皮也落盘可提升，
 *   ChatScreen 装配处一票决定）；null = 预览 ⇒ 只现算不落盘；非 null = 快照落该会话文件；
 * - [recordSettled]：DisplaySkin 现算收尾的记账入口——把**可缓存**的 Text/Thinking 条目交
 *   [DisplaySkinSnapshotStore] 去抖落盘（非皮肤类 part 的恒等映射不落盘：其现算是零正则早退，
 *   落盘纯冗余）。空脚本表 → ChatScreen 仍建柄，但 DisplaySkin 侧先行短路，零成本不变。
 */
class DisplaySkinHandle internal constructor(
    val scripts: List<RegexScript>,
    val scriptsStamp: String,
    val sessionKey: String?,
    private val store: DisplaySkinSnapshotStore,
) {    /** settle 记账：fresh = 本次现算的未命中条目（见 [CachedSkinParts.fresh]）。 */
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
}

/** ChatScreen 装配用工厂：脚本表指纹一次算（`remember(scripts)` 里调用）。 */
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

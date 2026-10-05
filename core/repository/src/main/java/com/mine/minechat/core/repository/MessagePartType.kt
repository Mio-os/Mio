package com.mine.minechat.core.repository

/**
 * `message_part.type` 列的字面量**唯一权威**（2026-09-27 自 [MessageRepositoryImpl] 私有常量与
 * [StorageStatsRepositoryImpl] 私有常量合并而来 —— 同一套字面量散在两处就是漂移的起点）。
 *
 * 为什么必须把值钉住：写侧落的是常量、读侧 `toPart()` 比的也是常量，**两侧同步**听上去很安全 ——
 * 但它恰恰意味着**改名不会报错**：常量一改，新写入的分片用新名，而库里**已有**的行仍是旧名
 * ⇒ 那些分片静默变成 `else -> null` 被丢弃（消息看着少了一段，无异常、无日志、编译期无感）。
 * 与 `ChatRole` 枚举名同一类陷阱，同理由 `MessagePartTypeContractTest` 焊死。
 *
 * `internal` 而非 `private`：契约测试在同一模块的 `test` 源集里要读到这些常量本身
 * （测试若自带一份字符串副本，就成了自己跟自己比，什么也锁不住）。
 */
internal object MessagePartType {
    const val THINKING = "thinking"
    const val TOOL = "tool"
    const val TEXT = "text"
    const val IMAGE = "image"
    const val DOCUMENT = "document"

    /** 上下文压缩摘要（[com.mine.minechat.core.model.ChatMessagePart.Summary]）；v18→v19 起存在。 */
    const val SUMMARY = "summary"
}
package com.mine.minechat.core.domain.repository

/**
 * 附件文件仓库（仅接口，实现在 core/repository）：收口应用私有目录里**附件文件的生命周期**（性能债务 #7）。
 *
 * 附件的唯一落点（P9-2 单段式，2026-11-02 对齐 rikkahub / Google 官方口径）：
 *
 *  - `filesDir/upload/`——**选择即落真相目录**。素材一选完就读进这里（此刻选择器授权还热着），
 *    没有暂存段、没有发送时的转正步骤——任何发送路径（UI / ADB / 程序化）拿到的都是真路径。
 *    此处的文件被 `message_part.content` 以 `file://` 绝对路径引用 ⇒ 只能按引用差集清扫
 *    （[sweepOrphans]）。
 *
 * 暂存段（`cacheDir/pending/`）已退役：Google 官方口径「cache 是一次性的（系统空间紧张随时清、
 * 读前要检查存在性）」——待发附件是用户输入的草稿内容，不该住在这种目录里；选完没发就退走的
 * 文件成为 upload 孤儿，统一由 [sweepOrphans] 兜底（启动 + 删消息/会话/助手时触发）。
 */
interface AttachmentRepository {

    /**
     * 差集清扫：`filesDir/upload/` 下**没有任何消息分片引用**、且最后修改时间早于 `now - keepYoungerThanMs`
     * 的文件逐个删除，返回删除个数。
     *
     * 两条必须守住的判据：
     *  - **引用集合来自不带 JOIN 的单表查询**（`MessagePartDao.loadAllAttachmentPaths`）：联表会把「引用
     *    集合」缩小到「联表走得通的行」，一条联不上会话/助手的消息所引用的文件会被误判成无引用而删掉。
     *    差集清扫的判据必须是「行是否存在」，不是「行能否联表走通」；
     *  - **年龄闸门**：文件名每次挑选都带毫秒 + 盐天然唯一，chip 移除即删、消息发送即被引用——
     *    「选完没发就退走」的孤儿从挑选那一刻起就在库中无引用。闸门默认 [DefaultKeepYoungerThanMs]，
     *    只删「明显已经凉了」的文件——宁可留到下一次再收，绝不误删正在编辑中的附件。
     *
     * @param keepYoungerThanMs 年龄闸门：比这个毫秒数更「年轻」的文件一律跳过。
     */
    suspend fun sweepOrphans(keepYoungerThanMs: Long = DefaultKeepYoungerThanMs): Int

    companion object {
        /** 附件真相目录名（`filesDir/` 下；选择即落这里）。 */
        const val UploadDirName = "upload"

        /**
         * 差集清扫的年龄闸门默认值：5 分钟。
         * 「选完没发」的孤儿从挑选起无引用，但正在编辑中的附件（选了还在打草稿）可能已有几分钟——
         * 闸门让启动清扫不误删它们；真实竞态窗口（发送链路「文件已落、消息行未落」）只有毫秒级，
         * 5 分钟是约 30 万倍余量。
         */
        const val DefaultKeepYoungerThanMs = 5 * 60 * 1000L
    }
}

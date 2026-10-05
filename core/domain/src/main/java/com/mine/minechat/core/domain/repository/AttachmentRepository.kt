package com.mine.minechat.core.domain.repository

/**
 * 附件文件仓库（仅接口，实现在 core/repository）：收口应用私有目录里**附件文件的生命周期**（性能债务 #7）。
 *
 * 附件的两个落点（目录名是本接口的常量，feature 层写文件时复用同一份，禁止各处再写字符串字面量）：
 *
 *  - `cacheDir/pending/`——**待发**。素材一选完就读进这里（此刻选择器授权还热着），此时**没有任何消息行
 *    引用它** ⇒ 可整目录无条件清理（[clearPending]）。
 *  - `filesDir/upload/`——**已发**。发送落库前由 `renameTo` 原地改名过来（同分区 ⇒ 原子、零拷贝、不再
 *    依赖任何授权）。此处的文件被 `message_part.content` 以 `file://` 绝对路径引用 ⇒ 只能按引用差集清扫
 *    （[sweepOrphans]）。
 *
 * 两段式换来的关键收益：**垃圾的产生端不必逐条路径打补丁**。待发段按定义可盲删（不跨进程），只有已发段
 * 才需要引用检查；而删除消息 / 截断子树 / 删会话 / 删助手这些路径的 FK 级联只删行、不删文件，故已发段
 * 统一由 [sweepOrphans] 兜底。
 */
interface AttachmentRepository {

    /**
     * 清空待发目录（进程启动时调用一次）：删掉 `cacheDir/pending/` 下的全部文件，返回删除个数。
     *
     * ⚠ **无需任何引用检查**——待发文件不跨进程：能在 pending 里的只可能是「本次进程内选了却没发出去」
     * （长按删掉 / 切了会话 / 进程被杀），进程一起来它们按定义就是垃圾。故本方法可以盲删整目录。
     */
    suspend fun clearPending(): Int

    /**
     * 差集清扫：`filesDir/upload/` 下**没有任何消息分片引用**、且最后修改时间早于 `now - keepYoungerThanMs`
     * 的文件逐个删除，返回删除个数。
     *
     * 两条必须守住的判据：
     *  - **引用集合来自不带 JOIN 的单表查询**（`MessagePartDao.loadAllAttachmentPaths`）：联表会把「引用
     *    集合」缩小到「联表走得通的行」，一条联不上会话/助手的消息所引用的文件会被误判成无引用而删掉。
     *    差集清扫的判据必须是「行是否存在」，不是「行能否联表走通」；
     *  - **年龄闸门**：发送链路里「文件先改名、消息行后落库」之间有毫秒级窗口，此间文件在库中确实无引用。
     *    闸门默认 [DefaultKeepYoungerThanMs]，只删「明显已经凉了」的文件——宁可留到下一次再收，绝不误删。
     *
     * @param keepYoungerThanMs 年龄闸门：比这个毫秒数更「年轻」的文件一律跳过。
     */
    suspend fun sweepOrphans(keepYoungerThanMs: Long = DefaultKeepYoungerThanMs): Int

    companion object {
        /** 已发附件目录名（`filesDir/` 下）。 */
        const val UploadDirName = "upload"

        /** 待发附件目录名（`cacheDir/` 下）。 */
        const val PendingDirName = "pending"

        /**
         * 差集清扫的年龄闸门默认值：5 分钟。
         * 真实竞态窗口只有毫秒级（见 [sweepOrphans]），5 分钟是约 30 万倍余量——既让「删完消息顺手一收」
         * 在同一进程内就能生效，又让系统时钟被向前跳变也几乎不可能撞进那个窗口。
         */
        const val DefaultKeepYoungerThanMs = 5 * 60 * 1000L
    }
}
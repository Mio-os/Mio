package com.mine.minechat.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * MVU 变量快照（表 `message_variable`）：一条消息**一份**变量状态，与 `message` 严格 1:1。
 *
 * 粒度 = **`message` 行**（不是 ST 的「楼层 + swipe」）：MineChat 每个版本本就是独立行 ⇒
 * 切版本 = 切变量、删消息/删会话由 CASCADE 自动随行，**不需要 `swipe_id` 列**。
 *
 * 主键即外键（`message_id`）：天然挡重、省一列一索引；写入一律 `@Upsert` 单行 ——
 * **与 `message_part` 的 delete+insert 全量重写形态刻意不同**（变量是「生成结束后才算出来的后到字段」，
 * 不是渲染内容块，详见方案 §2.3 的三条否决理由）。
 *
 * ⚠ **本表不声明 `@ColumnInfo(defaultValue)`**（与 `model.wire_id` / `context_tokens` /
 * `assistant.compress_*` 四列的历史先例不同）：那四列的库侧默认值是为**迁移期**「库侧 DEFAULT ≡ 实体默认」
 * 同源而钉的；本表建于**迁移链整体退役之后**、且全项目无任何手写 SQL `INSERT`（一律经 Room 走实体）
 * ⇒ 声明它只会白造一条**必须永续同步**的 schema 校验契约（Room 只对声明了默认值的列硬比库侧 DEFAULT）。
 * 默认值唯一权威 = 本类 Kotlin 属性默认值。
 *
 * 设计权威 → `design/功能/MVU变量/方案.md` §3.2。
 */
@Entity(
    tableName = "message_variable",
    foreignKeys = [
        ForeignKey(
            entity = MessageEntity::class,
            parentColumns = ["id"],
            childColumns = ["message_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class MessageVariableEntity(
    @PrimaryKey @ColumnInfo(name = "message_id") val messageId: String,
    /**
     * MVU 语义原样 JSON（每个值是 `[值, 更新条件]` 二元组，原样保真、**不拆列不拆行**）。
     * `""` = 被清理掏空（此时本行只剩锚点身份，看 [isSnapshot]），不是「变量为空对象」。
     */
    @ColumnInfo(name = "stat_data") val statData: String = "",
    /** 当楼显示值（`"0->6(原因)"` 形态）；null = 未计算。 */
    @ColumnInfo(name = "display_data") val displayData: String? = null,
    /** 本轮正文里的 `<UpdateVariable>` 原文 —— **逐楼重演的唯一依据**（正文被清理后仍可重算）。 */
    @ColumnInfo(name = "raw_update") val rawUpdate: String? = null,
    /** MVU 幂等账本：已参与初始化的世界书条目 id（JSON 对象），防重复合并同一 `[initvar]` 条目。 */
    @ColumnInfo(name = "initialized_lorebooks") val initializedLorebooks: String = "",
    /** `VariableUpdateStatus` 的字面量（**枚举名是落库契约，不得改名**——同 `ChatRole` 先例）。 */
    @ColumnInfo(name = "update_status") val updateStatus: String = "no_commands",
    /** 稀疏快照锚点（MVU `snapshot: true` 同名同义）：true = 清理不掏空本行。 */
    @ColumnInfo(name = "is_snapshot") val isSnapshot: Boolean = false,
    /** 解析引擎版本：解析规则变化后可按 [rawUpdate] 重算，并识别哪些行是旧规则算出来的。 */
    @ColumnInfo(name = "engine_version") val engineVersion: Int = 1,
    @ColumnInfo(name = "updated_at") val updatedAt: Long = 0L,
)
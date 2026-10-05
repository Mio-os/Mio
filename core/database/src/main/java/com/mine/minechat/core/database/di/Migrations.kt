package com.mine.minechat.core.database.di

import androidx.room.migration.Migration

// 主库增量迁移链（2026-09-29 自 DatabaseModule.kt 拆出；同日因超 300 行硬门再切两段，见下）。
// 迁移规矩：自 version=4 起走增量 Migration，不再 destructive 重建。每次 bump version 都写一个
// Migration(from, to) {} 追加进 MIGRATIONS；忘写迁移 Room 打开时会直接抛异常，逼你补，而非静默清库。
// internal（而非 private）：androidTest 的迁移链安全网（MigrationChainTest / MigrationDataTest）要直接引用
// 各迁移对象逐级验证；同模块关联编译可见，不出模块（包名不得改，改了 androidTest 的 import 全断）。
//
// **文件切分规则**（行数门）：本文件 = 链顺序权威 + **新迁移唯一落点**（v16 起的近期段）；
// v15 及以前住在同包 `MigrationsLegacy.kt`（早期段，只读不回改）。本文件逼近 300 行时再切一段新文件，
// 规则同上：新的进新文件、老的冻结。切分只是行数门，与「哪些迁移还生效」无关——全链照旧逐级跑。

// v16 → v17：「万物上 UUID」档 A——model 加 wire_id 列（请求用模型名，与主键解耦）。
// 存量行主键本来就是 wire 名 → 原样保留并回填进 wire_id（引用它的选中态/消息/知识库绑定全部继续有效）；
// 此后新模型行主键走随机 UUID（ModelRepositoryImpl.upsert 生成），同提供商同 wire 判重复用既有行。
internal val MIGRATION_16_17 = Migration(16, 17) { db ->
    db.execSQL("ALTER TABLE model ADD COLUMN wire_id TEXT NOT NULL DEFAULT ''")
    db.execSQL("UPDATE model SET wire_id = id")
}

// v17 → v18：world_book_entries 加 case_sensitive / match_whole_words 两列
// （ST matchKeys 条目级匹配选项，导入自 extensions.case_sensitive / extensions.match_whole_words；
// 缺省 0 ≡ ST 全局默认：大小写不敏感、子串匹配，存量行为零变化）。
internal val MIGRATION_17_18 = Migration(17, 18) { db ->
    db.execSQL("ALTER TABLE world_book_entries ADD COLUMN case_sensitive INTEGER NOT NULL DEFAULT 0")
    db.execSQL("ALTER TABLE world_book_entries ADD COLUMN match_whole_words INTEGER NOT NULL DEFAULT 0")
}

// v18 → v19：message_part 加 folded_from_id / folded_to_id 两列（仅上下文压缩摘要分片 `type='summary'` 用）。
// 可空无默认值 ⇒ 存量行恒 NULL（除摘要外无意义），老会话零行为变化。
// ⚠ 新 type 值 `'summary'` **不需要** schema 变更（`type` 是 TEXT，本就不约束取值域）——
// 真正的风险在回读侧字面量（旧版 APK 的 `toPart` 缺分支会静默丢分片），由 `MessagePartTypeContractTest` 钉住。
internal val MIGRATION_18_19 = Migration(18, 19) { db ->
    db.execSQL("ALTER TABLE message_part ADD COLUMN folded_from_id TEXT")
    db.execSQL("ALTER TABLE message_part ADD COLUMN folded_to_id TEXT")
}

// v19 → v20：assistant 加上下文压缩三列（见 design/功能/上下文压缩/方案.md §3.2）——
// compress_model_id（软引用，对齐 knowledge_base_id v16）/ compress_keep_count（保留条数，默认 15）/
// compress_threshold（自动压缩上闸，默认 0 = 关闭自动 ⇒ 存量助手零行为变化）。
// ⚠ **2026-09-29 补记（本段字面不回改，只加这条指路）**：后两列已由 `MIGRATION_22_23` 重建表删除
// （判定口径改「按聊天模型窗口百分比」，见 design/功能/自动压缩/方案.md §3.1）；本迁移仍在链上照跑，
// 但下文提到的 `Assistant.compressKeepCount` / `compressThreshold` 两个字段**在 `Assistant` 上已不存在**，别去找。
// ⚠ **不回填 v18_19**：那条已在阶段 1 随 APK 发出，改动它 = 新老库分叉。
// ⚠ `compress_keep_count` 的 `DEFAULT 15` 不是可选项：SQLite 的 ALTER TABLE ADD COLUMN 加 NOT NULL 列
// **必须带 DEFAULT**（存量行没地方取值，不带这句 Migration 直接执行失败）。
// 该值还必须与 `Assistant.compressKeepCount` 的默认值一致——但**没有任何测试钉住这条**：
// Room 导出的 schema 只在实体声明了 `@ColumnInfo(defaultValue=…)` 时才带 defaultValue，本项目沿既有先例
// （`knowledge_base_id` / `world_book_enabled` 等一律不声明）⇒ 校验时「期望无默认值」= 不比较。
// ⇒ 一致与否靠这条注释 + `MigrationDataTest` 的数据断言（存量行走 ALTER 的 DEFAULT、新助手走实体默认，
// 两者不一致的后果是「老助手与新助手的开箱保留条数不同」，不崩不脏，但属产品口径分叉）。
internal val MIGRATION_19_20 = Migration(19, 20) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN compress_model_id TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN compress_keep_count INTEGER NOT NULL DEFAULT 15")
    db.execSQL("ALTER TABLE assistant ADD COLUMN compress_threshold INTEGER NOT NULL DEFAULT 0")
}

// v20 → v21：assistant 加 compress_target_tokens（摘要目标 token，见方案 §7.1）。
// 一期是代码常量 `SUMMARY_TARGET_TOKENS = 1000`（内置固定值，拍板 #11），2026-09-28 改助手级可配 ⇒
// **DEFAULT 1000 ≡ 老行为**：存量助手升级后拿到的还是那个 1000，压缩结果逐字节不变（无静默行为漂移）。
// ⚠ `NOT NULL DEFAULT` 的必要性、以及「DEFAULT 必须 ≡ 实体默认值而 schema 校验不比较它」这两条契约
// 与上面 `MIGRATION_19_20` 的注释完全同源，不重复；数据断言见 `MigrationDataTest.v20升v21_…`。
internal val MIGRATION_20_21 = Migration(20, 21) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN compress_target_tokens INTEGER NOT NULL DEFAULT 1000")
}

// v21 → v22：model 加 context_tokens（模型级上下文窗口，token 数，用户手填；0 = 未配置）。
// 见 design/功能/模型上下文窗口/方案.md —— 本列当前**无消费方**（只存储/编辑/显示），
// 消费点由「压缩按窗口百分比」另立档案引入 ⇒ 存量模型行一律取 0，不做回填、不猜默认窗口（猜 = 静默按错分母）。
// ⚠ 本列的 DEFAULT 与 `ModelEntity` 的 `@ColumnInfo(defaultValue = "0")` 必须同源 —— 与 v19_20 那两条不同的是，
// 本列在实体侧**声明了**默认值 ⇒ Room 的 schema 校验会真的比较它（声明即校验，不声明即跳过）。
internal val MIGRATION_21_22 = Migration(21, 22) { db ->
    db.execSQL("ALTER TABLE model ADD COLUMN context_tokens INTEGER NOT NULL DEFAULT 0")
}

// v22 → v23：自动压缩判定改「按模型上下文窗口百分比」（design/功能/自动压缩/方案.md §3.1）——
// 旧两列退役：compress_threshold（绝对 token 上闸）→ compress_trigger_percent（窗口的百分之几触发，0 = 关闭）；
// compress_keep_count（保留条数）→ compress_keep_percent（保留窗口的百分之几；保留段改按 token 累加 ⇒ 条数是算出来的结果）。
//
// 为什么是**重建表**：SQLite 不能 DROP COLUMN（需 3.35+ = Android 14，而本项目 minSdk 26）。
// 口径与安全前提同 MIGRATION_9_10：**migration 期间外键约束尚未开启**（生成的 `MineChatDatabase_Impl.onOpen`
// 才 `PRAGMA foreign_keys = ON`，而它在 migrations 之后跑）⇒ 这里的 `DROP TABLE assistant` 不会级联删
// session（`session.assistant_id` 是 `onDelete = CASCADE`）。**将来谁往本迁移前面插一句
// `PRAGMA foreign_keys = ON` 都是灾难级改动**；安全网 = MigrationDataTest 的哨兵 session/message 断言。
//
// 存量行两个新列一律写 `0` / `30`（= 关闭自动 / 保留 30%）：旧阈值无法换算成百分比（分母当时恒为 0，
// 连窗口字段都还没有）⇒ 不猜、也不做「保留过去开/关意图」的 CASE 分支（那是拿用户没选过的数冒充他的选择）。
// 可见后果见方案 §5.2：升级后在用户亲手填窗口 + 拨出「关闭」之前，压缩整体静默。
//
// ⚠ 两个新列在实体侧**声明了** `@ColumnInfo(defaultValue=…)` ⇒ Room schema 校验会真比较库侧默认值，
// 故 CREATE 里的 `DEFAULT 0` / `DEFAULT 30` 不是装饰；其余 38 列不声明默认值 ⇒ 照现状逐列抄（9_10 重建后
// 无默认的列继续不带，11_12 及以后 ALTER 加上的 NOT NULL 列带原 DEFAULT）。
internal val MIGRATION_22_23 = Migration(22, 23) { db ->
    db.execSQL("ALTER TABLE assistant RENAME TO assistant_old")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `assistant` (" +
            "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `avatar` TEXT NOT NULL, `system_prompt` TEXT NOT NULL, " +
            "`model_id` TEXT, `description` TEXT NOT NULL DEFAULT '', `personality` TEXT NOT NULL DEFAULT '', " +
            "`scenario` TEXT NOT NULL DEFAULT '', `first_message` TEXT NOT NULL DEFAULT '', " +
            "`mes_examples` TEXT NOT NULL DEFAULT '', `nickname` TEXT NOT NULL DEFAULT '', " +
            "`group_only_greetings` TEXT NOT NULL DEFAULT '[]', `alternate_greetings` TEXT NOT NULL DEFAULT '[]', " +
            "`main_prompt_override` TEXT NOT NULL DEFAULT '', `post_history_instructions` TEXT NOT NULL DEFAULT '', " +
            "`creator_notes` TEXT NOT NULL DEFAULT '', `creator` TEXT NOT NULL DEFAULT '', " +
            "`character_version` TEXT NOT NULL DEFAULT '', `source` TEXT NOT NULL DEFAULT '', " +
            "`card_tags` TEXT NOT NULL DEFAULT '[]', `background` TEXT NOT NULL, " +
            "`use_gradient_background` INTEGER NOT NULL, `background_opacity` REAL NOT NULL, " +
            "`stream_output` INTEGER NOT NULL, `temperature` REAL, `top_p` REAL, " +
            "`thinking_config` TEXT NOT NULL DEFAULT '', `local_tools` TEXT NOT NULL, " +
            "`enabled_mcp_tools` TEXT NOT NULL, `knowledge_base_id` TEXT NOT NULL DEFAULT '', " +
            "`compress_model_id` TEXT NOT NULL DEFAULT '', " +
            "`compress_trigger_percent` INTEGER NOT NULL DEFAULT 0, " +
            "`compress_keep_percent` INTEGER NOT NULL DEFAULT 30, " +
            "`compress_target_tokens` INTEGER NOT NULL DEFAULT 1000, `preset_id` TEXT, " +
            "`world_book_enabled` INTEGER NOT NULL DEFAULT 1, `regex_enabled` INTEGER NOT NULL DEFAULT 1, " +
            "`sort_order` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"
    )
    db.execSQL(
        "INSERT INTO assistant (id, name, avatar, system_prompt, model_id, description, personality, " +
            "scenario, first_message, mes_examples, nickname, group_only_greetings, alternate_greetings, " +
            "main_prompt_override, post_history_instructions, creator_notes, creator, character_version, " +
            "source, card_tags, background, use_gradient_background, background_opacity, stream_output, " +
            "temperature, top_p, thinking_config, local_tools, enabled_mcp_tools, knowledge_base_id, " +
            "compress_model_id, compress_trigger_percent, compress_keep_percent, compress_target_tokens, " +
            "preset_id, world_book_enabled, regex_enabled, sort_order, created_at, updated_at) " +
            "SELECT id, name, avatar, system_prompt, model_id, description, personality, " +
            "scenario, first_message, mes_examples, nickname, group_only_greetings, alternate_greetings, " +
            "main_prompt_override, post_history_instructions, creator_notes, creator, character_version, " +
            "source, card_tags, background, use_gradient_background, background_opacity, stream_output, " +
            "temperature, top_p, thinking_config, local_tools, enabled_mcp_tools, knowledge_base_id, " +
            "compress_model_id, 0, 30, compress_target_tokens, " +
            "preset_id, world_book_enabled, regex_enabled, sort_order, created_at, updated_at FROM assistant_old"
    )
    db.execSQL("DROP TABLE assistant_old")
}

// v23 → v24：assistant 加 workenv_id（绑定的工作环境 id，软引用无 FK——工作区存储是文件系统即真相，
// 见 design/功能/workenv/方案.md D2/D4）。形态照 v15→v16 的 knowledge_base_id 先例（MigrationsLegacy.kt）：
// `NOT NULL DEFAULT ''`（空串 = 未绑定 ⇒ 存量助手零行为变化）。删工作区不回清此列，
// workenv_* 工具查不到即报「已删除，请重新绑定」可读错误。
// ⚠ 实体侧**不声明** defaultValue（照 knowledge_base_id 先例）⇒ Room schema 校验不比较库侧默认值，
// 数据一致性靠本注释 + `MigrationDataTest.v23升v24_…` 哨兵钉住（契约详解见 MIGRATION_19_20 注释，不重复）。
internal val MIGRATION_23_24 = Migration(23, 24) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN workenv_id TEXT NOT NULL DEFAULT ''")
}

internal val MIGRATIONS = arrayOf(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24)
package com.mine.minechat.core.database.di

import androidx.room.migration.Migration

// 早期迁移段（v4 → v15）：基础七表奠基 + ST 组装管线七表。
// 2026-09-29 拆文件（**只是行数门拆分，不是废弃**）：全链一度挤在 `Migrations.kt` 里共 309 行、超 300 硬门 ⇒
// 按 v16（「万物上 UUID」档 A）这个真实分期切成两段。本文件的迁移**全部照旧生效**（老装机升级仍逐级跑），
// 只是**永不新增**——新迁移一律追加到 `Migrations.kt`（链顺序权威 `MIGRATIONS` 数组也在那边）。
// ⚠ 已发出的迁移一律不回改（改了 = 新老库分叉），故本文件正常只读。
// 迁移规矩、`internal` 可见性理由 → `Migrations.kt` 头注（单一权威源，不在此重复）。

// v4 → v5：session 表加 pinned（置顶）列，默认 0（不置顶）
internal val MIGRATION_4_5 = Migration(4, 5) { db ->
    db.execSQL("ALTER TABLE session ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
}

// v5 → v6：assistant 表加 use_gradient_background（渐变背景开关，默认关）+ background_opacity（背景图不透明度，默认 1.0）
internal val MIGRATION_5_6 = Migration(5, 6) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN use_gradient_background INTEGER NOT NULL DEFAULT 0")
    db.execSQL("ALTER TABLE assistant ADD COLUMN background_opacity REAL NOT NULL DEFAULT 1.0")
}

// v6 → v7：assistant 表加 temperature（温度）+ top_p（采样参数，默认 1.0，先只存字段不接网络）
internal val MIGRATION_6_7 = Migration(6, 7) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN temperature REAL NOT NULL DEFAULT 1.0")
    db.execSQL("ALTER TABLE assistant ADD COLUMN top_p REAL NOT NULL DEFAULT 1.0")
}

// v8 → v9：assistant 加 local_tools + enabled_mcp_tools（本地工具名 / MCP server id，逗号分隔，默认空）+ 新建 mcp_server 表
internal val MIGRATION_8_9 = Migration(8, 9) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN local_tools TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN enabled_mcp_tools TEXT NOT NULL DEFAULT ''")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `mcp_server` (" +
            "`id` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL, " +
            "`transport` TEXT NOT NULL, " +
            "`url` TEXT NOT NULL, " +
            "`command` TEXT NOT NULL, " +
            "`args` TEXT NOT NULL, " +
            "`headers_json` TEXT NOT NULL, " +
            "`enabled` INTEGER NOT NULL, " +
            "`sort_order` INTEGER NOT NULL, " +
            "`created_at` INTEGER NOT NULL, " +
            "`updated_at` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"
    )
}

// v9 → v10：assistant 的 temperature/top_p 由 REAL NOT NULL 改 REAL 可空（null = 关闭、不写请求体）。
// SQLite 无法直接移除列上的 NOT NULL，重建 assistant 表（migration 期间外键约束尚未开启，安全）。
internal val MIGRATION_9_10 = Migration(9, 10) { db ->
    db.execSQL("ALTER TABLE assistant RENAME TO assistance_old")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `assistant` (" +
            "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `avatar` TEXT NOT NULL, " +
            "`system_prompt` TEXT NOT NULL, `model_id` TEXT, `background` TEXT NOT NULL, " +
            "`use_gradient_background` INTEGER NOT NULL, `background_opacity` REAL NOT NULL, " +
            "`stream_output` INTEGER NOT NULL, `temperature` REAL, `top_p` REAL, " +
            "`local_tools` TEXT NOT NULL, `enabled_mcp_tools` TEXT NOT NULL, " +
            "`sort_order` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
            "PRIMARY KEY(`id`))"
    )
    db.execSQL(
        "INSERT INTO assistant (id, name, avatar, system_prompt, model_id, background, " +
            "use_gradient_background, background_opacity, stream_output, temperature, top_p, " +
            "local_tools, enabled_mcp_tools, sort_order, created_at, updated_at) " +
            "SELECT id, name, avatar, system_prompt, model_id, background, " +
            "use_gradient_background, background_opacity, stream_output, temperature, top_p, " +
            "local_tools, enabled_mcp_tools, sort_order, created_at, updated_at FROM assistance_old"
    )
    db.execSQL("DROP TABLE assistance_old")
}

// v10 → v11：message_part 加 arguments 列（工具调用入参 JSON 原文，可空，仅工具分片写；老工具分片读回为空串）。
internal val MIGRATION_10_11 = Migration(10, 11) { db ->
    db.execSQL("ALTER TABLE message_part ADD COLUMN arguments TEXT")
}

// v11 → v12：assistant 加角色卡字段（对齐 MR 角色卡：基础六项 + 扩展 + 系统指令 + 附加信息；name 即角色名不另存）。
// 列表字段（备用开场白/群聊开场白/标签）存 JSON 数组字符串，默认 '[]'。
internal val MIGRATION_11_12 = Migration(11, 12) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN description TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN personality TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN scenario TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN first_message TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN mes_examples TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN nickname TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN group_only_greetings TEXT NOT NULL DEFAULT '[]'")
    db.execSQL("ALTER TABLE assistant ADD COLUMN alternate_greetings TEXT NOT NULL DEFAULT '[]'")
    db.execSQL("ALTER TABLE assistant ADD COLUMN main_prompt_override TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN post_history_instructions TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN creator_notes TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN creator TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN character_version TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN source TEXT NOT NULL DEFAULT ''")
    db.execSQL("ALTER TABLE assistant ADD COLUMN card_tags TEXT NOT NULL DEFAULT '[]'")
}

// v12 → v13：ST 组装管线奠基（见 design/功能/ST组装管线/方案.md §3/§7 Phase A）。
// 新建 7 表：presets/preset_entries（预设头+明细）、world_books/world_book_entries（世界书头+明细）、
// regex_scripts（正则三来源同表）、assistant_world_book/assistant_regex_script（助手↔全局项 引用连接表）；
// assistant 加 preset_id（软引用，可空）+ world_book_enabled/regex_enabled（助手级总开关，默认开）。
// FK 双级联管生命周期：私有项随助手生灭、预设内置正则随预设生灭、明细随头生灭、连接行随两端生灭。
// 复合主键前导列已覆盖 FK 的不另建索引；其余 FK 子列显式建 index_<表>_<列>。
internal val MIGRATION_12_13 = Migration(12, 13) { db ->
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `presets` (" +
            "`id` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL, " +
            "`is_default` INTEGER NOT NULL DEFAULT 0, " +
            "`model_params_json` TEXT NOT NULL DEFAULT '{}', " +
            "`created_at` INTEGER NOT NULL DEFAULT 0, " +
            "`updated_at` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`id`))"
    )
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `preset_entries` (" +
            "`preset_id` TEXT NOT NULL, " +
            "`entry_index` INTEGER NOT NULL, " +
            "`id` TEXT NOT NULL, " +
            "`identifier` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL DEFAULT '', " +
            "`enabled` INTEGER NOT NULL DEFAULT 1, " +
            "`role` TEXT NOT NULL DEFAULT 'system', " +
            "`content` TEXT NOT NULL DEFAULT '', " +
            "`injection_position` INTEGER, " +
            "`injection_depth` INTEGER, " +
            "`injection_order` INTEGER, " +
            "`system_prompt` INTEGER NOT NULL DEFAULT 0, " +
            "`marker` INTEGER NOT NULL DEFAULT 0, " +
            "`forbid_overrides` INTEGER NOT NULL DEFAULT 0, " +
            "`injection_trigger_json` TEXT NOT NULL DEFAULT '[]', " +
            "`mounted` INTEGER NOT NULL DEFAULT 1, " +
            "PRIMARY KEY(`preset_id`, `entry_index`), " +
            "FOREIGN KEY(`preset_id`) REFERENCES `presets`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `world_books` (" +
            "`id` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL, " +
            "`owner_assistant_id` TEXT, " +
            "`enabled` INTEGER NOT NULL DEFAULT 1, " +
            "`created_at` INTEGER NOT NULL DEFAULT 0, " +
            "`updated_at` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`id`), " +
            "FOREIGN KEY(`owner_assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_world_books_owner_assistant_id` ON `world_books` (`owner_assistant_id`)")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `world_book_entries` (" +
            "`world_book_id` TEXT NOT NULL, " +
            "`entry_id` TEXT NOT NULL, " +
            "`title` TEXT NOT NULL DEFAULT '', " +
            "`keys_json` TEXT NOT NULL DEFAULT '[]', " +
            "`keysecondary_json` TEXT NOT NULL DEFAULT '[]', " +
            "`content` TEXT NOT NULL DEFAULT '', " +
            "`enabled` INTEGER NOT NULL DEFAULT 1, " +
            "`constant` INTEGER NOT NULL DEFAULT 0, " +
            "`selective` INTEGER NOT NULL DEFAULT 0, " +
            "`selective_logic` INTEGER NOT NULL DEFAULT 0, " +
            "`position` INTEGER NOT NULL DEFAULT 1, " +
            "`depth` INTEGER NOT NULL DEFAULT 4, " +
            "`role` INTEGER NOT NULL DEFAULT 0, " +
            "`sort_order` INTEGER NOT NULL DEFAULT 100, " +
            "`probability` INTEGER NOT NULL DEFAULT 100, " +
            "`use_probability` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`world_book_id`, `entry_id`), " +
            "FOREIGN KEY(`world_book_id`) REFERENCES `world_books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `regex_scripts` (" +
            "`id` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL, " +
            "`owner_assistant_id` TEXT, " +
            "`preset_id` TEXT, " +
            "`scope` TEXT NOT NULL DEFAULT 'GLOBAL', " +
            "`find_regex` TEXT NOT NULL, " +
            "`replace_string` TEXT NOT NULL DEFAULT '', " +
            "`trim_strings_json` TEXT NOT NULL DEFAULT '[]', " +
            "`placement_json` TEXT NOT NULL DEFAULT '[]', " +
            "`disabled` INTEGER NOT NULL DEFAULT 0, " +
            "`markdown_only` INTEGER NOT NULL DEFAULT 0, " +
            "`prompt_only` INTEGER NOT NULL DEFAULT 0, " +
            "`substitute_regex` INTEGER NOT NULL DEFAULT 0, " +
            "`run_on_edit` INTEGER NOT NULL DEFAULT 1, " +
            "`min_depth` INTEGER, " +
            "`max_depth` INTEGER, " +
            "`created_at` INTEGER NOT NULL DEFAULT 0, " +
            "`updated_at` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`id`), " +
            "FOREIGN KEY(`owner_assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
            "FOREIGN KEY(`preset_id`) REFERENCES `presets`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_regex_scripts_owner_assistant_id` ON `regex_scripts` (`owner_assistant_id`)")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_regex_scripts_preset_id` ON `regex_scripts` (`preset_id`)")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `assistant_world_book` (" +
            "`assistant_id` TEXT NOT NULL, " +
            "`world_book_id` TEXT NOT NULL, " +
            "`sort_order` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`assistant_id`, `world_book_id`), " +
            "FOREIGN KEY(`assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
            "FOREIGN KEY(`world_book_id`) REFERENCES `world_books`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_assistant_world_book_world_book_id` ON `assistant_world_book` (`world_book_id`)")
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `assistant_regex_script` (" +
            "`assistant_id` TEXT NOT NULL, " +
            "`script_id` TEXT NOT NULL, " +
            "`sort_order` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`assistant_id`, `script_id`), " +
            "FOREIGN KEY(`assistant_id`) REFERENCES `assistant`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
            "FOREIGN KEY(`script_id`) REFERENCES `regex_scripts`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
    )
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_assistant_regex_script_script_id` ON `assistant_regex_script` (`script_id`)")
    db.execSQL("ALTER TABLE assistant ADD COLUMN preset_id TEXT")
    db.execSQL("ALTER TABLE assistant ADD COLUMN world_book_enabled INTEGER NOT NULL DEFAULT 1")
    db.execSQL("ALTER TABLE assistant ADD COLUMN regex_enabled INTEGER NOT NULL DEFAULT 1")
}

// v13 → v14：全局正则组制（组概念仅 GLOBAL 作用域；助手级/预设级跟宿主走不建组）。
// 新建 regex_groups 表 + regex_scripts 加 group_id 列（无 FK——SQLite 加列补不了约束，
// 重建表会踩 RENAME 改写子表 FK 引用的坑；删组级联删脚本由仓库层事务保证）。
// 纯 schema 迁移，不回填数据、不建默认组（产品决策：老数据不迁移，清应用数据重装）。
internal val MIGRATION_13_14 = Migration(13, 14) { db ->
    db.execSQL(
        "CREATE TABLE IF NOT EXISTS `regex_groups` (" +
            "`id` TEXT NOT NULL, " +
            "`name` TEXT NOT NULL, " +
            "`created_at` INTEGER NOT NULL DEFAULT 0, " +
            "`updated_at` INTEGER NOT NULL DEFAULT 0, " +
            "PRIMARY KEY(`id`))"
    )
    db.execSQL("ALTER TABLE regex_scripts ADD COLUMN group_id TEXT")
    db.execSQL("CREATE INDEX IF NOT EXISTS `index_regex_scripts_group_id` ON `regex_scripts` (`group_id`)")
}

// v14 → v15：assistant 加 thinking_config（助手级「思考」配置：请求体模板 + 推理强度档位 + 选中，
// ThinkingConfig 整包 JSON 字符串；空串 = 用默认配置 = 关闭档，存量助手零行为变化）。
internal val MIGRATION_14_15 = Migration(14, 15) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN thinking_config TEXT NOT NULL DEFAULT ''")
}

// v15 → v16：assistant 加 knowledge_base_id（RAG 知识库绑定，软引用无 FK——库在独立桶 knowledge.db；
// 空串 = 未绑定，删库不动此列，工具查不到即报未绑定。见 design/功能/RAG检索/方案.md §6.4）。
internal val MIGRATION_15_16 = Migration(15, 16) { db ->
    db.execSQL("ALTER TABLE assistant ADD COLUMN knowledge_base_id TEXT NOT NULL DEFAULT ''")
}
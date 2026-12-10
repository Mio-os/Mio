use crate::DbError;
use rusqlite::Connection;

pub fn apply_pragmas(conn: &Connection) -> Result<(), DbError> {
    conn.execute_batch(
        "PRAGMA journal_mode = WAL;
         PRAGMA synchronous = NORMAL;
         PRAGMA foreign_keys = ON;
         PRAGMA busy_timeout = 5000;",
    )?;
    Ok(())
}

/// 仅当新库缺表时按 Room `MioDatabase` v3 精确建表与建索引，绝不改动既有表或清数据。
pub fn ensure_core_schema(conn: &Connection) -> Result<(), DbError> {
    conn.execute_batch(
        "CREATE TABLE IF NOT EXISTS assistant (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            avatar TEXT NOT NULL DEFAULT '',
            description TEXT NOT NULL DEFAULT '',
            personality TEXT NOT NULL DEFAULT '',
            scenario TEXT NOT NULL DEFAULT '',
            first_message TEXT NOT NULL DEFAULT '',
            mes_examples TEXT NOT NULL DEFAULT '',
            alternate_greetings TEXT NOT NULL DEFAULT '[]',
            sort_order INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS provider (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            provider_type TEXT NOT NULL,
            base_url TEXT NOT NULL DEFAULT '',
            api_key TEXT NOT NULL DEFAULT '',
            path TEXT NOT NULL DEFAULT '',
            enabled INTEGER NOT NULL DEFAULT 1,
            sort_order INTEGER NOT NULL DEFAULT 0,
            provider_kind TEXT NOT NULL DEFAULT 'MODEL',
            thinking_passback INTEGER NOT NULL DEFAULT 1
        );
        CREATE TABLE IF NOT EXISTS model (
            id TEXT NOT NULL PRIMARY KEY,
            wire_id TEXT NOT NULL,
            display_name TEXT NOT NULL,
            provider_id TEXT NOT NULL,
            model_type TEXT NOT NULL DEFAULT 'CHAT',
            input_modalities TEXT NOT NULL DEFAULT 'TEXT',
            output_modalities TEXT NOT NULL DEFAULT 'TEXT',
            context_tokens INTEGER NOT NULL DEFAULT 0,
            temperature REAL,
            top_p REAL,
            max_output_tokens INTEGER,
            thinking_config TEXT,
            capability_config TEXT NOT NULL DEFAULT '',
            enabled INTEGER NOT NULL DEFAULT 1
        );
        CREATE INDEX IF NOT EXISTS index_model_provider_id ON model(provider_id);

        CREATE TABLE IF NOT EXISTS session (
            id TEXT NOT NULL PRIMARY KEY,
            assistant_id TEXT,
            title TEXT NOT NULL,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0,
            pinned INTEGER NOT NULL DEFAULT 0,
            parent_session_id TEXT,
            origin_message_id TEXT,
            session_type TEXT NOT NULL DEFAULT 'MAIN',
            depth INTEGER NOT NULL DEFAULT 0,
            workspace_cwd TEXT NOT NULL DEFAULT '/workspace',
            workspace_binding_id TEXT NOT NULL DEFAULT ''
        );
        CREATE INDEX IF NOT EXISTS index_session_assistant_id ON session(assistant_id);

        CREATE TABLE IF NOT EXISTS agent_config (
            scope TEXT NOT NULL,
            owner_id TEXT NOT NULL,
            overrides_json TEXT NOT NULL DEFAULT '{}',
            baseline_json TEXT NOT NULL DEFAULT '{}',
            baseline_source_json TEXT NOT NULL DEFAULT '{}',
            updated_at INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(scope, owner_id)
        );

        CREATE TABLE IF NOT EXISTS message (
            id TEXT NOT NULL PRIMARY KEY,
            session_id TEXT NOT NULL,
            role TEXT NOT NULL,
            slot_id TEXT NOT NULL,
            slot_order INTEGER NOT NULL DEFAULT 0,
            version_index INTEGER NOT NULL DEFAULT 0,
            is_selected INTEGER NOT NULL DEFAULT 1,
            preview TEXT NOT NULL DEFAULT '',
            source TEXT,
            receipt_placement TEXT,
            model_id TEXT,
            created_at INTEGER NOT NULL DEFAULT 0,
            finished_at INTEGER,
            stats_json TEXT NOT NULL DEFAULT ''
        );
        CREATE INDEX IF NOT EXISTS index_message_session_id ON message(session_id);
        CREATE INDEX IF NOT EXISTS index_message_slot_id ON message(slot_id);
        CREATE INDEX IF NOT EXISTS index_message_session_slot_order ON message(session_id, slot_order);

        CREATE TABLE IF NOT EXISTS message_part (
            id TEXT NOT NULL PRIMARY KEY,
            message_id TEXT NOT NULL,
            type TEXT NOT NULL,
            part_index INTEGER NOT NULL,
            content TEXT NOT NULL DEFAULT '',
            name TEXT,
            created_at INTEGER,
            finished_at INTEGER,
            arguments TEXT,
            folded_from_id TEXT,
            folded_to_id TEXT,
            tool_call_id TEXT,
            signature TEXT,
            FOREIGN KEY(message_id) REFERENCES message(id) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS index_message_part_message_id ON message_part(message_id);

        CREATE TABLE IF NOT EXISTS session_permission (
            session_id TEXT NOT NULL PRIMARY KEY,
            mode TEXT NOT NULL,
            grant_id TEXT,
            updated_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS server_setting (
            namespace TEXT NOT NULL,
            key TEXT NOT NULL,
            value TEXT NOT NULL,
            updated_at INTEGER NOT NULL DEFAULT 0,
            PRIMARY KEY(namespace, key)
        );

        CREATE TABLE IF NOT EXISTS presets (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            squash_system_messages INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0
        );

        CREATE TABLE IF NOT EXISTS preset_entries (
            preset_id TEXT NOT NULL,
            entry_index INTEGER NOT NULL,
            identifier TEXT NOT NULL,
            name TEXT NOT NULL DEFAULT '',
            enabled INTEGER NOT NULL DEFAULT 1,
            role TEXT NOT NULL DEFAULT 'system',
            content TEXT NOT NULL DEFAULT '',
            injection_position INTEGER,
            injection_depth INTEGER,
            injection_order INTEGER,
            system_prompt INTEGER NOT NULL DEFAULT 0,
            marker INTEGER NOT NULL DEFAULT 0,
            forbid_overrides INTEGER NOT NULL DEFAULT 0,
            mounted INTEGER NOT NULL DEFAULT 1,
            PRIMARY KEY(preset_id, entry_index),
            FOREIGN KEY(preset_id) REFERENCES presets(id) ON UPDATE NO ACTION ON DELETE CASCADE
        );

        CREATE TABLE IF NOT EXISTS regex_groups (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            owner_assistant_id TEXT,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY(owner_assistant_id) REFERENCES assistant(id) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE UNIQUE INDEX IF NOT EXISTS index_regex_groups_owner_assistant_id ON regex_groups(owner_assistant_id);

        CREATE TABLE IF NOT EXISTS regex_scripts (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            group_id TEXT,
            sort_order INTEGER NOT NULL DEFAULT 0,
            find_regex TEXT NOT NULL,
            replace_string TEXT NOT NULL DEFAULT '',
            trim_strings_json TEXT NOT NULL DEFAULT '[]',
            placement_json TEXT NOT NULL DEFAULT '[]',
            disabled INTEGER NOT NULL DEFAULT 0,
            min_depth INTEGER,
            max_depth INTEGER,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY(group_id) REFERENCES regex_groups(id) ON UPDATE NO ACTION ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS index_regex_scripts_group_id_sort_order ON regex_scripts(group_id, sort_order);

        CREATE TABLE IF NOT EXISTS mcp_server (
            id TEXT NOT NULL PRIMARY KEY,
            name TEXT NOT NULL,
            transport TEXT NOT NULL,
            url TEXT NOT NULL DEFAULT '',
            command TEXT NOT NULL DEFAULT '',
            args TEXT NOT NULL DEFAULT '',
            headers_json TEXT NOT NULL DEFAULT '',
            enabled INTEGER NOT NULL DEFAULT 1,
            sort_order INTEGER NOT NULL DEFAULT 0,
            created_at INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL DEFAULT 0
        );",
    )?;
    Ok(())
}

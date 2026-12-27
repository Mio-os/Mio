use crate::entities::now_ms;
use crate::DbError;
use mio_model::{PresetEntry, RegexGroup, RegexPlacement, RegexScope, RegexScript, TavernPreset};
use rusqlite::{params, Connection, OptionalExtension};
use uuid::Uuid;

// ---- Presets CRUD ----

pub fn list_presets(conn: &Connection) -> Result<Vec<TavernPreset>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, name, squash_system_messages FROM presets ORDER BY created_at ASC, name ASC",
    )?;
    let heads: Vec<(String, String, bool)> = stmt
        .query_map([], |r| {
            Ok((r.get(0)?, r.get(1)?, r.get::<_, i64>(2)? != 0))
        })?
        .collect::<Result<Vec<_>, _>>()?;

    let mut out = Vec::with_capacity(heads.len());
    for (id, name, squash) in heads {
        let entries = load_preset_entries(conn, &id)?;
        out.push(TavernPreset {
            id,
            name,
            squash_system_messages: squash,
            entries,
        });
    }
    Ok(out)
}

pub fn get_preset(conn: &Connection, id: &str) -> Result<Option<TavernPreset>, DbError> {
    let head: Option<(String, String, bool)> = conn
        .query_row(
            "SELECT id, name, squash_system_messages FROM presets WHERE id = ?1",
            params![id],
            |r| Ok((r.get(0)?, r.get(1)?, r.get::<_, i64>(2)? != 0)),
        )
        .optional()?;
    let Some((id, name, squash)) = head else {
        return Ok(None);
    };
    let entries = load_preset_entries(conn, &id)?;
    Ok(Some(TavernPreset {
        id,
        name,
        squash_system_messages: squash,
        entries,
    }))
}

pub fn upsert_preset(conn: &Connection, preset: &TavernPreset) -> Result<(), DbError> {
    upsert_preset_at(conn, preset, now_ms())
}

pub fn upsert_preset_at(
    conn: &Connection,
    preset: &TavernPreset,
    timestamp_ms: i64,
) -> Result<(), DbError> {
    let tx = conn.unchecked_transaction()?;
    tx.execute(
        "INSERT INTO presets (id, name, squash_system_messages, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?4)
         ON CONFLICT(id) DO UPDATE SET
           name=excluded.name,
           squash_system_messages=excluded.squash_system_messages,
           updated_at=excluded.updated_at",
        params![
            preset.id,
            preset.name,
            i64::from(preset.squash_system_messages),
            timestamp_ms,
        ],
    )?;
    tx.execute(
        "DELETE FROM preset_entries WHERE preset_id = ?1",
        params![preset.id],
    )?;
    let mut stmt = tx.prepare(
        "INSERT INTO preset_entries (
            preset_id, entry_index, identifier, name, enabled, role, content,
            injection_position, injection_depth, injection_order,
            system_prompt, marker, forbid_overrides, mounted
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14)",
    )?;
    let mut used_indices = std::collections::HashSet::with_capacity(preset.entries.len());
    let mut next_free: i32 = 0;
    for entry in &preset.entries {
        let idx = if entry.entry_index >= 0 && used_indices.insert(entry.entry_index) {
            entry.entry_index
        } else {
            while !used_indices.insert(next_free) {
                next_free = next_free.saturating_add(1);
            }
            let allocated = next_free;
            next_free = next_free.saturating_add(1);
            allocated
        };
        stmt.execute(params![
            preset.id,
            idx,
            entry.identifier,
            entry.name,
            i64::from(entry.enabled),
            entry.role,
            entry.content,
            entry.injection_position,
            entry.injection_depth,
            entry.injection_order,
            i64::from(entry.system_prompt),
            i64::from(entry.marker),
            i64::from(entry.forbid_overrides),
            i64::from(entry.mounted),
        ])?;
    }
    drop(stmt);
    tx.commit()?;
    Ok(())
}

pub fn ensure_preset_exists(conn: &Connection, preset_id: &str) -> Result<Result<(), String>, DbError> {
    let trimmed = preset_id.trim();
    if trimmed.is_empty() {
        return Ok(Err("字段 'presetId' 不能为空".to_string()));
    }
    let exists: bool = conn
        .query_row(
            "SELECT 1 FROM presets WHERE id = ?1 LIMIT 1",
            params![trimmed],
            |_| Ok(true),
        )
        .optional()?
        .unwrap_or(false);
    if !exists {
        return Ok(Err(format!("预设 '{trimmed}' 不存在")));
    }
    Ok(Ok(()))
}

fn rewrite_deleted_preset_in_json(raw: &str, deleted_id: &str) -> Option<String> {
    if !raw.contains(deleted_id) {
        return None;
    }
    let mut val: serde_json::Value = serde_json::from_str(raw).ok()?;
    let obj = val.as_object_mut()?;
    let matches = obj
        .get("presetId")
        .and_then(serde_json::Value::as_str)
        .is_some_and(|s| s.trim() == deleted_id);
    if !matches {
        return None;
    }
    obj.insert(
        "presetId".to_string(),
        serde_json::Value::String(mio_model::BUILTIN_PRESET_ID.to_string()),
    );
    serde_json::to_string(&val).ok()
}

pub fn delete_preset(conn: &Connection, id: &str) -> Result<(), DbError> {
    if mio_model::is_builtin_preset_id(id) {
        return Err(DbError::Rejected(format!("内置预设（{id}）不可删除。")));
    }
    let tx = conn.unchecked_transaction()?;
    tx.execute("DELETE FROM presets WHERE id = ?1", params![id])?;
    let rows: Vec<(String, String, String, Option<String>)> = {
        let mut stmt = tx.prepare(
            "SELECT scope, owner_id, overrides_json, baseline_json FROM agent_config",
        )?;
        let mapped = stmt.query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?)))?;
        mapped.collect::<Result<Vec<_>, _>>()?
    };
    let now = now_ms();
    for (scope, owner_id, overrides_json, baseline_json) in rows {
        let next_ov = rewrite_deleted_preset_in_json(&overrides_json, id);
        let next_base = baseline_json
            .as_deref()
            .and_then(|b| rewrite_deleted_preset_in_json(b, id));
        if next_ov.is_some() || next_base.is_some() {
            let final_ov = next_ov.unwrap_or(overrides_json);
            let final_base = next_base.or(baseline_json);
            tx.execute(
                "UPDATE agent_config SET overrides_json = ?1, baseline_json = ?2, updated_at = ?3
                 WHERE scope = ?4 AND owner_id = ?5",
                params![final_ov, final_base, now, scope, owner_id],
            )?;
        }
    }
    tx.commit()?;
    Ok(())
}

fn load_preset_entries(conn: &Connection, preset_id: &str) -> Result<Vec<PresetEntry>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT entry_index, identifier, name, enabled, role, content,
                injection_position, injection_depth, injection_order,
                system_prompt, marker, forbid_overrides, mounted
         FROM preset_entries WHERE preset_id = ?1 ORDER BY entry_index ASC",
    )?;
    let rows = stmt.query_map(params![preset_id], |r| {
        Ok(PresetEntry {
            entry_index: r.get(0)?,
            identifier: r.get(1)?,
            name: r.get(2)?,
            enabled: r.get::<_, i64>(3)? != 0,
            role: r.get(4)?,
            content: r.get(5)?,
            injection_position: r.get(6)?,
            injection_depth: r.get(7)?,
            injection_order: r.get(8)?,
            system_prompt: r.get::<_, i64>(9)? != 0,
            marker: r.get::<_, i64>(10)? != 0,
            forbid_overrides: r.get::<_, i64>(11)? != 0,
            mounted: r.get::<_, i64>(12)? != 0,
        })
    })?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

// ---- Regex Groups & Scripts CRUD ----

pub fn list_regex_groups(conn: &Connection) -> Result<Vec<RegexGroup>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT g.id, g.name, g.owner_assistant_id, COUNT(s.id)
         FROM regex_groups g
         LEFT JOIN regex_scripts s ON s.group_id = g.id
         WHERE g.owner_assistant_id IS NULL
         GROUP BY g.id
         ORDER BY g.created_at ASC, g.name ASC",
    )?;
    let rows = stmt.query_map([], map_regex_group)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn list_all_regex_groups(conn: &Connection) -> Result<Vec<RegexGroup>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT g.id, g.name, g.owner_assistant_id, COUNT(s.id)
         FROM regex_groups g
         LEFT JOIN regex_scripts s ON s.group_id = g.id
         GROUP BY g.id
         ORDER BY g.created_at ASC, g.name ASC",
    )?;
    let rows = stmt.query_map([], map_regex_group)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn get_regex_group(conn: &Connection, id: &str) -> Result<Option<RegexGroup>, DbError> {
    conn.query_row(
        "SELECT g.id, g.name, g.owner_assistant_id, COUNT(s.id)
         FROM regex_groups g
         LEFT JOIN regex_scripts s ON s.group_id = g.id
         WHERE g.id = ?1
         GROUP BY g.id",
        params![id],
        map_regex_group,
    )
    .optional()
    .map_err(Into::into)
}

fn map_regex_group(r: &rusqlite::Row<'_>) -> rusqlite::Result<RegexGroup> {
    Ok(RegexGroup {
        id: r.get(0)?,
        name: r.get(1)?,
        owner_assistant_id: r.get(2)?,
        script_count: r.get::<_, i64>(3)? as i32,
    })
}

pub fn create_regex_group(
    conn: &Connection,
    name: &str,
    owner_assistant_id: Option<&str>,
) -> Result<String, DbError> {
    let id = Uuid::new_v4().to_string();
    let now = now_ms();
    conn.execute(
        "INSERT INTO regex_groups (id, name, owner_assistant_id, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?4)",
        params![id, name, owner_assistant_id, now],
    )?;
    Ok(id)
}

pub fn rename_regex_group(conn: &Connection, id: &str, name: &str) -> Result<(), DbError> {
    conn.execute(
        "UPDATE regex_groups SET name = ?1, updated_at = ?2 WHERE id = ?3",
        params![name, now_ms(), id],
    )?;
    Ok(())
}

pub fn delete_regex_group(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM regex_groups WHERE id = ?1", params![id])?;
    Ok(())
}

pub fn list_global_regex_scripts(conn: &Connection) -> Result<Vec<RegexScript>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT s.id, s.name, g.owner_assistant_id, s.group_id, s.sort_order,
                s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                s.disabled, s.min_depth, s.max_depth
         FROM regex_scripts s
         LEFT JOIN regex_groups g ON s.group_id = g.id
         WHERE g.owner_assistant_id IS NULL
         ORDER BY s.sort_order ASC, s.created_at ASC",
    )?;
    let rows = stmt.query_map([], map_regex_script)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn list_scoped_regex_scripts(conn: &Connection) -> Result<Vec<RegexScript>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT s.id, s.name, g.owner_assistant_id, s.group_id, s.sort_order,
                s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                s.disabled, s.min_depth, s.max_depth
         FROM regex_scripts s
         INNER JOIN regex_groups g ON s.group_id = g.id
         WHERE g.owner_assistant_id IS NOT NULL
         ORDER BY s.sort_order ASC, s.created_at ASC",
    )?;
    let rows = stmt.query_map([], map_regex_script)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn list_regex_scripts_by_group(
    conn: &Connection,
    group_id: &str,
) -> Result<Vec<RegexScript>, DbError> {
    if group_id == mio_model::UNGROUPED_REGEX_GROUP_ID {
        let mut stmt = conn.prepare(
            "SELECT s.id, s.name, NULL, s.group_id, s.sort_order,
                    s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                    s.disabled, s.min_depth, s.max_depth
             FROM regex_scripts s
             WHERE s.group_id IS NULL
             ORDER BY s.sort_order ASC, s.created_at ASC",
        )?;
        let rows = stmt.query_map([], map_regex_script)?;
        return rows.collect::<Result<Vec<_>, _>>().map_err(Into::into);
    }
    let mut stmt = conn.prepare(
        "SELECT s.id, s.name, g.owner_assistant_id, s.group_id, s.sort_order,
                s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                s.disabled, s.min_depth, s.max_depth
         FROM regex_scripts s
         LEFT JOIN regex_groups g ON s.group_id = g.id
         WHERE s.group_id = ?1
         ORDER BY s.sort_order ASC, s.created_at ASC",
    )?;
    let rows = stmt.query_map(params![group_id], map_regex_script)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn list_private_regex_scripts(
    conn: &Connection,
    assistant_id: &str,
) -> Result<Vec<RegexScript>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT s.id, s.name, g.owner_assistant_id, s.group_id, s.sort_order,
                s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                s.disabled, s.min_depth, s.max_depth
         FROM regex_scripts s
         INNER JOIN regex_groups g ON s.group_id = g.id
         WHERE g.owner_assistant_id = ?1
         ORDER BY s.sort_order ASC, s.created_at ASC",
    )?;
    let rows = stmt.query_map(params![assistant_id], map_regex_script)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn get_regex_script(conn: &Connection, id: &str) -> Result<Option<RegexScript>, DbError> {
    conn.query_row(
        "SELECT s.id, s.name, g.owner_assistant_id, s.group_id, s.sort_order,
                s.find_regex, s.replace_string, s.trim_strings_json, s.placement_json,
                s.disabled, s.min_depth, s.max_depth
         FROM regex_scripts s
         LEFT JOIN regex_groups g ON s.group_id = g.id
         WHERE s.id = ?1",
        params![id],
        map_regex_script,
    )
    .optional()
    .map_err(Into::into)
}

pub fn upsert_regex_script(conn: &Connection, script: &RegexScript) -> Result<(), DbError> {
    let now = now_ms();
    let tx = conn.unchecked_transaction()?;
    // 角色私有正则自动归入/创建 assistant-regex:{ownerId}（「私有正则」）；
    // 全局正则未指定 groupId 时直接落 NULL（保持唯一「未分组」语义，绝不自动新建实体「未分类」分组）。
    let resolved_group_id: Option<String> = if let Some(owner_id) = script
        .owner_assistant_id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let existing_gid: Option<String> = tx
            .query_row(
                "SELECT id FROM regex_groups WHERE owner_assistant_id = ?1 LIMIT 1",
                params![owner_id],
                |r| r.get(0),
            )
            .optional()?;
        match existing_gid {
            Some(gid) => Some(gid),
            None => {
                let gid = format!("assistant-regex:{owner_id}");
                tx.execute(
                    "INSERT OR IGNORE INTO regex_groups (id, name, owner_assistant_id, created_at, updated_at)
                     VALUES (?1, ?2, ?3, ?4, ?4)",
                    params![gid, "私有正则", owner_id, now],
                )?;
                Some(gid)
            }
        }
    } else {
        script
            .group_id
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned)
    };
    let trim_json = serde_json::to_string(&script.trim_strings).unwrap_or_else(|_| "[]".into());
    let placement_codes: Vec<i32> = script.placement.iter().map(|p| p.code()).collect();
    let placement_json = serde_json::to_string(&placement_codes).unwrap_or_else(|_| "[]".into());
    tx.execute(
        "INSERT INTO regex_scripts (
            id, name, group_id, sort_order, find_regex, replace_string,
            trim_strings_json, placement_json, disabled, min_depth, max_depth,
            created_at, updated_at
         ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?12)
         ON CONFLICT(id) DO UPDATE SET
            name=excluded.name,
            group_id=excluded.group_id,
            sort_order=excluded.sort_order,
            find_regex=excluded.find_regex,
            replace_string=excluded.replace_string,
            trim_strings_json=excluded.trim_strings_json,
            placement_json=excluded.placement_json,
            disabled=excluded.disabled,
            min_depth=excluded.min_depth,
            max_depth=excluded.max_depth,
            updated_at=excluded.updated_at",
        params![
            script.id,
            script.name,
            resolved_group_id,
            script.sort_order,
            script.find_regex,
            script.replace_string,
            trim_json,
            placement_json,
            i64::from(script.disabled),
            script.min_depth,
            script.max_depth,
            now,
        ],
    )?;
    tx.commit()?;
    Ok(())
}

pub fn delete_regex_script(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM regex_scripts WHERE id = ?1", params![id])?;
    Ok(())
}

fn map_regex_script(r: &rusqlite::Row<'_>) -> rusqlite::Result<RegexScript> {
    let owner: Option<String> = r.get(2)?;
    let trim_raw: String = r.get(7)?;
    let place_raw: String = r.get(8)?;
    let trim_strings: Vec<String> = serde_json::from_str(&trim_raw).unwrap_or_default();
    let placement: Vec<RegexPlacement> = serde_json::from_str::<Vec<i32>>(&place_raw)
        .unwrap_or_default()
        .into_iter()
        .filter_map(RegexPlacement::from_code)
        .collect();
    let scope = if owner.is_some() {
        RegexScope::Scoped
    } else {
        RegexScope::Global
    };
    Ok(RegexScript {
        id: r.get(0)?,
        name: r.get(1)?,
        owner_assistant_id: owner,
        group_id: r.get(3)?,
        scope,
        sort_order: r.get(4)?,
        find_regex: r.get(5)?,
        replace_string: r.get(6)?,
        trim_strings,
        placement,
        disabled: r.get::<_, i64>(9)? != 0,
        min_depth: r.get(10)?,
        max_depth: r.get(11)?,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::MioDb;

    fn sample_entry(idx: i32, id: &str) -> PresetEntry {
        PresetEntry {
            entry_index: idx,
            identifier: id.into(),
            name: id.into(),
            enabled: true,
            role: "system".into(),
            content: format!("content-{id}"),
            injection_position: None,
            injection_depth: None,
            injection_order: None,
            system_prompt: false,
            marker: false,
            forbid_overrides: false,
            mounted: true,
        }
    }

    #[test]
    fn upsert_preset_deduplicates_colliding_and_negative_entry_indices() {
        let db = MioDb::open_in_memory().unwrap();
        let preset = TavernPreset {
            id: "preset-dup-idx".into(),
            name: "Dup Test".into(),
            squash_system_messages: false,
            entries: vec![
                sample_entry(0, "a"),
                sample_entry(0, "b"),
                sample_entry(-1, "c"),
                sample_entry(5, "d"),
                sample_entry(5, "e"),
            ],
        };
        db.upsert_preset(&preset).expect("duplicate entry_index must not fail UNIQUE PK");
        let loaded = db.get_preset("preset-dup-idx").unwrap().unwrap();
        assert_eq!(loaded.entries.len(), 5);
        let indices: std::collections::HashSet<i32> =
            loaded.entries.iter().map(|e| e.entry_index).collect();
        assert_eq!(indices.len(), 5);
        assert!(loaded.entries.iter().any(|e| e.identifier == "d" && e.entry_index == 5));
    }

    #[test]
    fn delete_preset_rewrites_bound_agent_config_overrides_and_baseline_to_builtin_default() {
        let db = MioDb::open_in_memory().unwrap();
        let custom = TavernPreset {
            id: "p-custom".into(),
            name: "Custom Preset".into(),
            squash_system_messages: false,
            entries: vec![sample_entry(0, "main")],
        };
        let keep = TavernPreset {
            id: "p-keep".into(),
            name: "Keep Preset".into(),
            squash_system_messages: false,
            entries: vec![sample_entry(0, "main")],
        };
        db.upsert_preset(&custom).unwrap();
        db.upsert_preset(&keep).unwrap();

        // Bind p-custom in GLOBAL (overrides_json), WORKSPACE (overrides_json),
        // and SESSION (both overrides_json AND baseline_json), plus non-matching control rows.
        db.put_global_config(&serde_json::json!({
            "presetId": "p-custom",
            "regexEnabled": false
        }))
        .unwrap();
        db.put_workspace_config("ws-bound", &serde_json::json!({ "presetId": "p-custom" }))
            .unwrap()
            .unwrap();
        db.put_workspace_config("ws-keep", &serde_json::json!({ "presetId": "p-keep" }))
            .unwrap()
            .unwrap();
        db.with_conn(|c| {
            c.execute(
                "INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
                 VALUES ('SESSION', 's-bound', ?1, ?2, NULL, 100)",
                params![
                    serde_json::json!({ "presetId": "p-custom", "chatModelId": "m-1" }).to_string(),
                    serde_json::json!({ "presetId": "p-custom", "sandboxMode": "strict" }).to_string(),
                ],
            )?;
            c.execute(
                "INSERT INTO agent_config (scope, owner_id, overrides_json, baseline_json, baseline_source_json, updated_at)
                 VALUES ('SESSION', 's-prefix', ?1, NULL, NULL, 100)",
                params![
                    serde_json::json!({ "presetId": "p-custom-extra" }).to_string(),
                ],
            )?;
            Ok(())
        })
        .unwrap();

        db.delete_preset("p-custom").expect("delete custom preset");
        assert!(db.get_preset("p-custom").unwrap().is_none());

        let global_after = db.get_global_config().unwrap();
        assert_eq!(global_after["presetId"], mio_model::BUILTIN_PRESET_ID);
        assert_eq!(global_after["regexEnabled"], false);

        let ws_bound = db.get_workspace_config("ws-bound").unwrap();
        assert_eq!(ws_bound.overrides["presetId"], mio_model::BUILTIN_PRESET_ID);
        assert_eq!(ws_bound.effective["presetId"], mio_model::BUILTIN_PRESET_ID);

        let ws_keep = db.get_workspace_config("ws-keep").unwrap();
        assert_eq!(ws_keep.overrides["presetId"], "p-keep");

        db.with_conn(|c| {
            let (ov_raw, base_raw): (String, Option<String>) = c.query_row(
                "SELECT overrides_json, baseline_json FROM agent_config WHERE scope='SESSION' AND owner_id='s-bound'",
                [],
                |r| Ok((r.get(0)?, r.get(1)?)),
            )?;
            let ov: serde_json::Value = serde_json::from_str(&ov_raw).unwrap();
            let base: serde_json::Value = serde_json::from_str(base_raw.as_deref().unwrap()).unwrap();
            assert_eq!(ov["presetId"], mio_model::BUILTIN_PRESET_ID);
            assert_eq!(ov["chatModelId"], "m-1");
            assert_eq!(base["presetId"], mio_model::BUILTIN_PRESET_ID);
            assert_eq!(base["sandboxMode"], "strict");

            // Substring prefix match must NOT be rewritten
            let prefix_raw: String = c.query_row(
                "SELECT overrides_json FROM agent_config WHERE scope='SESSION' AND owner_id='s-prefix'",
                [],
                |r| r.get(0),
            )?;
            let prefix_val: serde_json::Value = serde_json::from_str(&prefix_raw).unwrap();
            assert_eq!(prefix_val["presetId"], "p-custom-extra");

            // GLOBAL baseline_json must remain NULL
            let global_base: Option<String> = c.query_row(
                "SELECT baseline_json FROM agent_config WHERE scope='GLOBAL' AND owner_id=''",
                [],
                |r| r.get(0),
            )?;
            assert!(global_base.is_none());
            Ok(())
        })
        .unwrap();
    }
}

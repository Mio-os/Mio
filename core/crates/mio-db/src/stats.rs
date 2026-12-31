use crate::DbError;
use chrono::{Duration, Local, NaiveDate, TimeZone};
use mio_model::{
    AssistantUsage, AssistantUsageSummary, DailyUsagePoint, ModelUsageSummary, StorageStats,
    UsageMetrics, UsageNodeProfile, UsageStats,
};
use rusqlite::Connection;
use std::collections::{BTreeMap, BTreeSet, HashMap};

pub fn compute_usage_stats(conn: &Connection) -> Result<UsageStats, DbError> {
    compute_usage_stats_as_of(conn, Local::now().date_naive())
}

fn compute_usage_stats_as_of(conn: &Connection, today_date: NaiveDate) -> Result<UsageStats, DbError> {
    let today_key = today_date.format("%Y-%m-%d").to_string();
    let d7_key = (today_date - Duration::days(6)).format("%Y-%m-%d").to_string();
    let d30_key = (today_date - Duration::days(29)).format("%Y-%m-%d").to_string();

    let mut assistants: HashMap<String, (String, String)> = HashMap::new();
    {
        let mut stmt = conn.prepare("SELECT id, name, avatar FROM assistant")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
            ))
        })?;
        for row in rows.flatten() {
            assistants.insert(row.0, (row.1, row.2));
        }
    }

    let mut providers: HashMap<String, String> = HashMap::new();
    {
        let mut stmt = conn.prepare("SELECT id, provider_type FROM provider")?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        for row in rows.flatten() {
            providers.insert(row.0, row.1);
        }
    }

    let mut models: HashMap<String, (String, String, String)> = HashMap::new();
    {
        let mut stmt = conn.prepare("SELECT id, wire_id, display_name, provider_id FROM model")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, String>(3)?,
            ))
        })?;
        for (id, wire_id, display_name, provider_id) in rows.flatten() {
            let ptype = providers.get(&provider_id).cloned().unwrap_or_default();
            models.insert(id, (wire_id, display_name, ptype));
        }
    }

    let mut session_assistant: HashMap<String, String> = HashMap::new();
    let mut main_sessions = 0i32;
    let mut subagent_sessions = 0i32;
    let mut first_used_at = i64::MAX;
    let mut assistant_session_counts: HashMap<String, i64> = HashMap::new();
    {
        let mut stmt =
            conn.prepare("SELECT id, COALESCE(assistant_id, ''), session_type, created_at FROM session")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
                r.get::<_, i64>(3)?,
            ))
        })?;
        for (sid, aid, stype, created_at) in rows.flatten() {
            if created_at > 0 {
                first_used_at = first_used_at.min(created_at);
            }
            if stype.eq_ignore_ascii_case("SUBAGENT") {
                subagent_sessions += 1;
            } else {
                main_sessions += 1;
            }
            if !aid.is_empty() {
                *assistant_session_counts.entry(aid.clone()).or_default() += 1;
            }
            session_assistant.insert(sid, aid);
        }
    }

    let mut today = UsageMetrics::default();
    let mut last7 = UsageMetrics::default();
    let mut last30 = UsageMetrics::default();
    let mut total = UsageMetrics::default();
    let mut daily_map: BTreeMap<String, DailyUsagePoint> = BTreeMap::new();
    let mut active_days: BTreeSet<String> = BTreeSet::new();

    let mut by_asst_total: HashMap<String, AssistantUsageSummary> = HashMap::new();
    let mut by_asst_today: HashMap<String, AssistantUsageSummary> = HashMap::new();
    let mut by_asst_7d: HashMap<String, AssistantUsageSummary> = HashMap::new();
    let mut by_asst_30d: HashMap<String, AssistantUsageSummary> = HashMap::new();

    let mut by_model_total: HashMap<String, ModelUsageSummary> = HashMap::new();
    let mut by_model_today: HashMap<String, ModelUsageSummary> = HashMap::new();
    let mut by_model_7d: HashMap<String, ModelUsageSummary> = HashMap::new();
    let mut by_model_30d: HashMap<String, ModelUsageSummary> = HashMap::new();

    {
        let mut stmt = conn.prepare(
            "SELECT session_id, role, model_id, created_at, COALESCE(stats_json, '') FROM message",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, Option<String>>(2)?,
                r.get::<_, i64>(3)?,
                r.get::<_, String>(4)?,
            ))
        })?;

        for (sid, role, model_id, created_at, stats_json) in rows.flatten() {
            if created_at > 0 {
                first_used_at = first_used_at.min(created_at);
            }
            let day = if created_at > 0 {
                let d = epoch_ms_to_local_ymd(created_at);
                active_days.insert(d.clone());
                Some(d)
            } else {
                None
            };
            let is_today = day.as_deref() == Some(today_key.as_str());
            let is_7d = day
                .as_deref()
                .is_some_and(|d| d >= d7_key.as_str() && d <= today_key.as_str());
            let is_30d = day
                .as_deref()
                .is_some_and(|d| d >= d30_key.as_str() && d <= today_key.as_str());
            let Some(parsed_role) = mio_model::ChatRole::try_parse_db(&role) else {
                continue;
            };
            let is_user = parsed_role == mio_model::ChatRole::User;
            let parsed = parse_stats_row(&stats_json);

            accumulate_metrics(&mut total, is_user, &parsed);
            if is_today {
                accumulate_metrics(&mut today, is_user, &parsed);
            }
            if is_7d {
                accumulate_metrics(&mut last7, is_user, &parsed);
            }
            if is_30d {
                accumulate_metrics(&mut last30, is_user, &parsed);
            }

            if is_30d {
                if let Some(day_key) = day.as_ref() {
                    let dp = daily_map
                        .entry(day_key.clone())
                        .or_insert_with(|| DailyUsagePoint {
                            day: day_key.clone(),
                            ..Default::default()
                        });
                    dp.prompt_tokens += parsed.prompt_tokens;
                    dp.completion_tokens += parsed.completion_tokens;
                    dp.cached_tokens += parsed.cached_tokens;
                    if is_user {
                        dp.user_messages += 1;
                    } else {
                        dp.assistant_messages += 1;
                    }
                    dp.request_count += parsed.request_count;
                }
            }

            let aid = session_assistant.get(&sid).cloned().unwrap_or_default();
            if !aid.is_empty() {
                let (aname, aavatar) = assistants
                    .get(&aid)
                    .cloned()
                    .unwrap_or_else(|| (aid.clone(), String::new()));
                let scount = assistant_session_counts.get(&aid).copied().unwrap_or(0);
                accumulate_assistant(&mut by_asst_total, &aid, &aname, &aavatar, scount, is_user, &parsed);
                if is_today {
                    accumulate_assistant(&mut by_asst_today, &aid, &aname, &aavatar, scount, is_user, &parsed);
                }
                if is_7d {
                    accumulate_assistant(&mut by_asst_7d, &aid, &aname, &aavatar, scount, is_user, &parsed);
                }
                if is_30d {
                    accumulate_assistant(&mut by_asst_30d, &aid, &aname, &aavatar, scount, is_user, &parsed);
                }
            }

            if !is_user {
                if let Some(mid) = model_id.filter(|s| !s.trim().is_empty()) {
                    let (wire_id, display_name, provider_type) = models
                        .get(&mid)
                        .cloned()
                        .unwrap_or_else(|| (mid.clone(), mid.clone(), String::new()));
                    accumulate_model(&mut by_model_total, &wire_id, &display_name, &provider_type, &parsed);
                    if is_today {
                        accumulate_model(&mut by_model_today, &wire_id, &display_name, &provider_type, &parsed);
                    }
                    if is_7d {
                        accumulate_model(&mut by_model_7d, &wire_id, &display_name, &provider_type, &parsed);
                    }
                    if is_30d {
                        accumulate_model(&mut by_model_30d, &wire_id, &display_name, &provider_type, &parsed);
                    }
                }
            }
        }
    }

    // 1:1 对齐 JVM UsageStatsRepositoryImpl：始终补齐近 30 个连续自然日，无数据日填 0。
    let daily_series: Vec<DailyUsagePoint> = (0..30)
        .rev()
        .map(|offset| {
            let d = (today_date - Duration::days(offset))
                .format("%Y-%m-%d")
                .to_string();
            daily_map.remove(&d).unwrap_or(DailyUsagePoint {
                day: d,
                ..Default::default()
            })
        })
        .collect();

    let node_profile = UsageNodeProfile {
        first_used_at: if first_used_at == i64::MAX { 0 } else { first_used_at },
        active_days: active_days.len() as i32,
        total_sessions_created: (main_sessions + subagent_sessions) as i64,
        current_main_sessions: main_sessions,
        current_subagent_sessions: subagent_sessions,
        assistant_count: assistants.len() as i32,
        model_count: models.len() as i32,
        provider_count: providers.len() as i32,
    };

    Ok(UsageStats {
        today,
        last7_days: last7,
        last30_days: last30,
        total,
        daily_series,
        by_assistant: sort_assistants(by_asst_total),
        by_model: sort_models(by_model_total),
        by_assistant_today: sort_assistants(by_asst_today),
        by_model_today: sort_models(by_model_today),
        by_assistant7d: sort_assistants(by_asst_7d),
        by_model7d: sort_models(by_model_7d),
        by_assistant30d: sort_assistants(by_asst_30d),
        by_model30d: sort_models(by_model_30d),
        node_profile,
    })
}

pub fn compute_storage_stats(
    conn: &Connection,
    image_count: i32,
    image_bytes: i64,
    document_count: i32,
    document_bytes: i64,
) -> Result<StorageStats, DbError> {
    let mut assistants: HashMap<String, (String, String)> = HashMap::new();
    {
        let mut stmt = conn.prepare("SELECT id, name, avatar FROM assistant")?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, String>(1)?,
                r.get::<_, String>(2)?,
            ))
        })?;
        for (id, name, avatar) in rows.flatten() {
            assistants.insert(id, (name, avatar));
        }
    }

    let mut text_bytes = 0i64;
    let mut text_char_count = 0i64;
    let mut per_asst: HashMap<String, AssistantUsage> = HashMap::new();

    {
        // SQLite 侧直接按 assistant_id 聚合字节数与字符数，避免把整库所有 message_part.content 整段拷入 Rust 内存
        let mut stmt = conn.prepare(
            "SELECT COALESCE(s.assistant_id, ''),
                    COALESCE(SUM(LENGTH(CAST(mp.content AS BLOB))), 0),
                    COALESCE(SUM(LENGTH(mp.content)), 0)
             FROM message_part mp
             INNER JOIN message m ON mp.message_id = m.id
             INNER JOIN session s ON m.session_id = s.id
             WHERE mp.type != 'native_state'
             GROUP BY COALESCE(s.assistant_id, '')",
        )?;
        let rows = stmt.query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, i64>(1)?,
                r.get::<_, i64>(2)?,
            ))
        })?;
        for (aid, b, c) in rows.flatten() {
            text_bytes += b;
            text_char_count += c;
            if !aid.is_empty() {
                let (aname, aavatar) = assistants
                    .get(&aid)
                    .cloned()
                    .unwrap_or_else(|| (aid.clone(), String::new()));
                let entry = per_asst.entry(aid.clone()).or_insert_with(|| AssistantUsage {
                    assistant_id: aid,
                    assistant_name: aname,
                    assistant_avatar: aavatar,
                    ..Default::default()
                });
                entry.text_bytes += b;
            }
        }
    }

    let mut assistant_usages: Vec<AssistantUsage> = per_asst.into_values().collect();
    assistant_usages.sort_by(|a, b| {
        let ta = a.text_bytes + a.image_bytes + a.document_bytes;
        let tb = b.text_bytes + b.image_bytes + b.document_bytes;
        tb.cmp(&ta)
    });

    Ok(StorageStats {
        text_bytes,
        image_bytes,
        document_bytes,
        text_char_count,
        image_count,
        document_count,
        assistant_usages,
    })
}

#[derive(Default)]
struct ParsedRowStats {
    prompt_tokens: i64,
    completion_tokens: i64,
    cached_tokens: i64,
    request_count: i64,
    model_time_ms: i64,
    tool_time_ms: i64,
    ttft_sum_ms: i64,
    ttft_count: i64,
}

fn parse_stats_row(raw: &str) -> ParsedRowStats {
    if raw.trim().is_empty() {
        return ParsedRowStats::default();
    }
    let Ok(v) = serde_json::from_str::<serde_json::Value>(raw) else {
        return ParsedRowStats::default();
    };
    let u = v.get("usage");
    let s = v.get("stats");
    ParsedRowStats {
        prompt_tokens: u.and_then(|x| x.get("promptTokens")).and_then(|x| x.as_i64()).unwrap_or(0),
        completion_tokens: u.and_then(|x| x.get("completionTokens")).and_then(|x| x.as_i64()).unwrap_or(0),
        cached_tokens: u.and_then(|x| x.get("cachedTokens")).and_then(|x| x.as_i64()).unwrap_or(0),
        request_count: s.and_then(|x| x.get("requestCount")).and_then(|x| x.as_i64()).unwrap_or(0),
        model_time_ms: s.and_then(|x| x.get("modelTimeMs")).and_then(|x| x.as_i64()).unwrap_or(0),
        tool_time_ms: s.and_then(|x| x.get("toolTimeMs")).and_then(|x| x.as_i64()).unwrap_or(0),
        ttft_sum_ms: s.and_then(|x| x.get("ttftSumMs")).and_then(|x| x.as_i64()).unwrap_or(0),
        ttft_count: s.and_then(|x| x.get("ttftCount")).and_then(|x| x.as_i64()).unwrap_or(0),
    }
}

fn accumulate_metrics(m: &mut UsageMetrics, is_user: bool, r: &ParsedRowStats) {
    m.prompt_tokens += r.prompt_tokens;
    m.completion_tokens += r.completion_tokens;
    m.cached_tokens += r.cached_tokens;
    if is_user {
        m.user_messages += 1;
    } else {
        m.assistant_messages += 1;
    }
    m.request_count += r.request_count;
    m.model_time_ms += r.model_time_ms;
    m.tool_time_ms += r.tool_time_ms;
    m.ttft_sum_ms += r.ttft_sum_ms;
    m.ttft_count += r.ttft_count;
}

fn accumulate_assistant(
    map: &mut HashMap<String, AssistantUsageSummary>,
    id: &str,
    name: &str,
    avatar: &str,
    session_count: i64,
    is_user: bool,
    r: &ParsedRowStats,
) {
    let e = map
        .entry(id.to_string())
        .or_insert_with(|| AssistantUsageSummary {
            assistant_id: id.to_string(),
            name: name.to_string(),
            avatar: avatar.to_string(),
            session_count,
            ..Default::default()
        });
    e.prompt_tokens += r.prompt_tokens;
    e.completion_tokens += r.completion_tokens;
    e.cached_tokens += r.cached_tokens;
    if is_user {
        e.user_messages += 1;
    } else {
        e.assistant_messages += 1;
    }
    e.request_count += r.request_count;
}

fn accumulate_model(
    map: &mut HashMap<String, ModelUsageSummary>,
    wire_id: &str,
    display_name: &str,
    provider_type: &str,
    r: &ParsedRowStats,
) {
    let e = map
        .entry(wire_id.to_string())
        .or_insert_with(|| ModelUsageSummary {
            model_wire_id: wire_id.to_string(),
            display_name: display_name.to_string(),
            provider_type: provider_type.to_string(),
            ..Default::default()
        });
    e.prompt_tokens += r.prompt_tokens;
    e.completion_tokens += r.completion_tokens;
    e.cached_tokens += r.cached_tokens;
    e.assistant_messages += 1;
    e.request_count += r.request_count;
    e.model_time_ms += r.model_time_ms;
}

fn sort_assistants(map: HashMap<String, AssistantUsageSummary>) -> Vec<AssistantUsageSummary> {
    let mut v: Vec<_> = map.into_values().collect();
    v.sort_by_key(|a| std::cmp::Reverse(a.prompt_tokens + a.completion_tokens));
    v
}

fn sort_models(map: HashMap<String, ModelUsageSummary>) -> Vec<ModelUsageSummary> {
    let mut v: Vec<_> = map.into_values().collect();
    v.sort_by_key(|a| std::cmp::Reverse(a.prompt_tokens + a.completion_tokens));
    v
}

/// 本地时区日期转换：`epoch_ms -> "YYYY-MM-DD"`（对齐 JVM `ZoneId.systemDefault()`）。
fn epoch_ms_to_local_ymd(epoch_ms: i64) -> String {
    match Local.timestamp_millis_opt(epoch_ms).single() {
        Some(dt) => dt.format("%Y-%m-%d").to_string(),
        None => chrono::DateTime::from_timestamp_millis(epoch_ms)
            .map(|dt| dt.format("%Y-%m-%d").to_string())
            .unwrap_or_else(|| "1970-01-01".to_string()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::ensure_core_schema;

    fn local_noon_ms(date: NaiveDate) -> i64 {
        let naive = date.and_hms_opt(12, 0, 0).unwrap();
        Local
            .from_local_datetime(&naive)
            .earliest()
            .expect("valid local datetime")
            .timestamp_millis()
    }

    #[test]
    fn daily_series_always_backfills_30_consecutive_days_even_for_single_day_usage() {
        let conn = Connection::open_in_memory().unwrap();
        ensure_core_schema(&conn).unwrap();

        let today = NaiveDate::from_ymd_opt(2026, 12, 14).unwrap();
        let today_ms = local_noon_ms(today);
        let four_days_ago_ms = local_noon_ms(today - Duration::days(4));

        // 空库同样输出 30 个连续自然日（全 0）
        let empty = compute_usage_stats_as_of(&conn, today).unwrap();
        assert_eq!(empty.daily_series.len(), 30);
        assert_eq!(empty.daily_series.first().unwrap().day, "2026-11-15");
        assert_eq!(empty.daily_series.last().unwrap().day, "2026-12-14");
        assert!(empty.daily_series.iter().all(|p| p.prompt_tokens == 0 && p.user_messages == 0));

        // 仅写入「今天」1 天数据，也必须补齐前 29 天为 0
        conn.execute(
            "INSERT INTO session(id, title, created_at, updated_at, pinned, session_type, depth, workspace_cwd, workspace_binding_id) \
             VALUES('s1', 'test', ?1, ?1, 0, 'MAIN', 0, '', '')",
            [today_ms],
        )
        .unwrap();
        let stats_json = r#"{"usage":{"promptTokens":1200,"completionTokens":300,"cachedTokens":200},"stats":{"requestCount":1}}"#;
        conn.execute(
            "INSERT INTO message(id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at, stats_json) \
             VALUES('m1', 's1', 'Assistant', 'slot1', 0, 0, 1, 'hi', ?1, ?2)",
            rusqlite::params![today_ms, stats_json],
        )
        .unwrap();

        let single_day = compute_usage_stats_as_of(&conn, today).unwrap();
        assert_eq!(single_day.daily_series.len(), 30);
        assert_eq!(single_day.daily_series[29].day, "2026-12-14");
        assert_eq!(single_day.daily_series[29].prompt_tokens, 1200);
        assert_eq!(single_day.daily_series[29].completion_tokens, 300);
        assert_eq!(single_day.daily_series[29].assistant_messages, 1);
        assert!(single_day.daily_series[..29]
            .iter()
            .all(|p| p.prompt_tokens == 0 && p.completion_tokens == 0));

        // 再插入 4 天前稀疏数据，中间空白日仍保持连续补 0
        conn.execute(
            "INSERT INTO message(id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at, stats_json) \
             VALUES('m2', 's1', 'User', 'slot2', 1, 0, 1, 'hello', ?1, '')",
            rusqlite::params![four_days_ago_ms],
        )
        .unwrap();

        let sparse = compute_usage_stats_as_of(&conn, today).unwrap();
        assert_eq!(sparse.daily_series.len(), 30);
        assert_eq!(sparse.daily_series[25].day, "2026-12-10");
        assert_eq!(sparse.daily_series[25].user_messages, 1);
        assert_eq!(sparse.daily_series[26].day, "2026-12-11");
        assert_eq!(sparse.daily_series[26].user_messages, 0);
        assert_eq!(sparse.last7_days.user_messages, 1);
        assert_eq!(sparse.last7_days.assistant_messages, 1);
    }

    #[test]
    fn storage_stats_excludes_native_state_parts() {
        let conn = Connection::open_in_memory().unwrap();
        ensure_core_schema(&conn).unwrap();
        conn.execute(
            "INSERT INTO assistant(id, name, avatar, description, personality, scenario, first_message, mes_examples, alternate_greetings, sort_order, created_at, updated_at)
             VALUES('a1', 'Mio', '', '', '', '', '', '', '[]', 0, 100, 100)",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO session(id, assistant_id, title, created_at, updated_at, pinned, session_type, depth, workspace_cwd, workspace_binding_id)
             VALUES('s1', 'a1', 'test', 100, 100, 0, 'MAIN', 0, '', '')",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO message(id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at, stats_json)
             VALUES('m1', 's1', 'Assistant', 'slot1', 0, 0, 1, 'hello', 100, '')",
            [],
        )
        .unwrap();
        let big_native = format!(r#"{{"protocol":"claude","payload":{{"signature":"{}"}}}}"#, "z".repeat(4096));
        conn.execute(
            "INSERT INTO message_part(id, message_id, type, part_index, content)
             VALUES('p1', 'm1', 'text', 0, 'hello'),
                   ('p2', 'm1', 'native_state', 1, ?1)",
            rusqlite::params![big_native],
        )
        .unwrap();

        let stats = compute_storage_stats(&conn, 0, 0, 0, 0).unwrap();
        assert_eq!(stats.text_bytes, 5);
        assert_eq!(stats.text_char_count, 5);
        assert_eq!(stats.assistant_usages.len(), 1);
        assert_eq!(stats.assistant_usages[0].text_bytes, 5);
    }

    #[test]
    fn storage_stats_counts_multibyte_utf8_bytes_and_chars_accurately_and_usage_excludes_future_days()
    {
        let conn = Connection::open_in_memory().unwrap();
        ensure_core_schema(&conn).unwrap();
        let today = NaiveDate::from_ymd_opt(2026, 12, 14).unwrap();
        let today_ms = local_noon_ms(today);
        let future_ms = local_noon_ms(today + Duration::days(3));

        conn.execute(
            "INSERT INTO assistant(id, name, avatar, description, personality, scenario, first_message, mes_examples, alternate_greetings, sort_order, created_at, updated_at)
             VALUES('a1', 'Mio', '', '', '', '', '', '', '[]', 0, 100, 100)",
            [],
        )
        .unwrap();
        conn.execute(
            "INSERT INTO session(id, assistant_id, title, created_at, updated_at, pinned, session_type, depth, workspace_cwd, workspace_binding_id)
             VALUES('s1', 'a1', 'test', ?1, ?1, 0, 'MAIN', 0, '', '')",
            [today_ms],
        )
        .unwrap();
        let stats_json = r#"{"usage":{"promptTokens":100,"completionTokens":50,"cachedTokens":0},"stats":{"requestCount":1}}"#;
        conn.execute(
            "INSERT INTO message(id, session_id, role, slot_id, slot_order, version_index, is_selected, preview, created_at, stats_json)
             VALUES('m-today', 's1', 'Assistant', 'sl1', 0, 0, 1, 'hi', ?1, ?2),
                   ('m-future', 's1', 'Assistant', 'sl2', 1, 0, 1, 'future', ?3, ?2)",
            rusqlite::params![today_ms, stats_json, future_ms],
        )
        .unwrap();
        // ASCII (1B) + 2 CJK chars (6B) + 4-byte Emoji 🚀 (4B) = 11 bytes, 4 chars
        let sample = "A你好🚀";
        assert_eq!(sample.len(), 11);
        assert_eq!(sample.chars().count(), 4);
        conn.execute(
            "INSERT INTO message_part(id, message_id, type, part_index, content)
             VALUES('p1', 'm-today', 'text', 0, ?1)",
            rusqlite::params![sample],
        )
        .unwrap();

        let storage = compute_storage_stats(&conn, 0, 0, 0, 0).unwrap();
        assert_eq!(storage.text_bytes, 11);
        assert_eq!(storage.text_char_count, 4);
        assert_eq!(storage.assistant_usages[0].text_bytes, 11);

        // 未来日期的消息仍计入 total，但不得污染 today / last7_days / last30_days
        let usage = compute_usage_stats_as_of(&conn, today).unwrap();
        assert_eq!(usage.total.assistant_messages, 2);
        assert_eq!(usage.today.assistant_messages, 1);
        assert_eq!(usage.last7_days.assistant_messages, 1);
        assert_eq!(usage.last30_days.assistant_messages, 1);
        assert_eq!(usage.last7_days.prompt_tokens, 100);
        assert_eq!(usage.last30_days.prompt_tokens, 100);
    }
}

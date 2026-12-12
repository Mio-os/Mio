use crate::DbError;
use mio_model::{
    AssistantUsage, AssistantUsageSummary, DailyUsagePoint, ModelUsageSummary, StorageStats,
    UsageMetrics, UsageNodeProfile, UsageStats,
};
use rusqlite::Connection;
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::time::{SystemTime, UNIX_EPOCH};

const MS_PER_DAY: i64 = 86_400_000;

pub fn compute_usage_stats(conn: &Connection) -> Result<UsageStats, DbError> {
    let now_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0);
    let today_start = (now_ms / MS_PER_DAY) * MS_PER_DAY;
    let d7_start = today_start - 6 * MS_PER_DAY;
    let d30_start = today_start - 29 * MS_PER_DAY;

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
            let day = epoch_ms_to_ymd(created_at);
            if created_at > 0 {
                active_days.insert(day.clone());
            }
            let is_user = role.eq_ignore_ascii_case("User");
            let parsed = parse_stats_row(&stats_json);

            accumulate_metrics(&mut total, is_user, &parsed);
            if created_at >= today_start {
                accumulate_metrics(&mut today, is_user, &parsed);
            }
            if created_at >= d7_start {
                accumulate_metrics(&mut last7, is_user, &parsed);
            }
            if created_at >= d30_start {
                accumulate_metrics(&mut last30, is_user, &parsed);
            }

            if created_at >= d30_start {
                let dp = daily_map
                    .entry(day.clone())
                    .or_insert_with(|| DailyUsagePoint {
                        day: day.clone(),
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

            let aid = session_assistant.get(&sid).cloned().unwrap_or_default();
            if !aid.is_empty() {
                let (aname, aavatar) = assistants
                    .get(&aid)
                    .cloned()
                    .unwrap_or_else(|| (aid.clone(), String::new()));
                let scount = assistant_session_counts.get(&aid).copied().unwrap_or(0);
                accumulate_assistant(&mut by_asst_total, &aid, &aname, &aavatar, scount, is_user, &parsed);
                if created_at >= today_start {
                    accumulate_assistant(&mut by_asst_today, &aid, &aname, &aavatar, scount, is_user, &parsed);
                }
                if created_at >= d7_start {
                    accumulate_assistant(&mut by_asst_7d, &aid, &aname, &aavatar, scount, is_user, &parsed);
                }
                if created_at >= d30_start {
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
                    if created_at >= today_start {
                        accumulate_model(&mut by_model_today, &wire_id, &display_name, &provider_type, &parsed);
                    }
                    if created_at >= d7_start {
                        accumulate_model(&mut by_model_7d, &wire_id, &display_name, &provider_type, &parsed);
                    }
                    if created_at >= d30_start {
                        accumulate_model(&mut by_model_30d, &wire_id, &display_name, &provider_type, &parsed);
                    }
                }
            }
        }
    }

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
        daily_series: daily_map.into_values().collect(),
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
        let mut stmt = conn.prepare(
            "SELECT COALESCE(s.assistant_id, ''), mp.content
             FROM message_part mp
             INNER JOIN message m ON mp.message_id = m.id
             INNER JOIN session s ON m.session_id = s.id",
        )?;
        let rows = stmt.query_map([], |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)))?;
        for (aid, content) in rows.flatten() {
            let b = content.len() as i64;
            let c = content.chars().count() as i64;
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

/// Howard Hinnant 无依赖公历转换：`epoch_ms -> "YYYY-MM-DD"` (UTC)。
fn epoch_ms_to_ymd(epoch_ms: i64) -> String {
    let z = epoch_ms.div_euclid(MS_PER_DAY) + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let y = (yoe as i64) + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    format!("{y:04}-{m:02}-{d:02}")
}

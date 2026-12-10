use chrono::{DateTime, Datelike, Duration as ChronoDuration, Local, TimeZone, Timelike};
use mio_model::{AutomationTask, AutomationTriggerKind};
use std::collections::BTreeSet;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};

/// 纯 Rust 5 段 Unix Cron 解析器（分/时/日/月/周，支持 `*`、`*/n`、`a-b`、`a-b/n`、逗号列表）。
#[derive(Debug, Clone)]
pub struct CronExpr {
    minutes: BTreeSet<u32>,
    hours: BTreeSet<u32>,
    days: BTreeSet<u32>,
    months: BTreeSet<u32>,
    weekdays: BTreeSet<u32>,
    either_day: bool,
}

impl CronExpr {
    pub fn parse(expr: &str) -> Result<Self, String> {
        let parts: Vec<&str> = expr.split_whitespace().collect();
        if parts.len() != 5 {
            return Err(format!("Cron 表达式必须是 5 段（分 时 日 月 周）：{expr}"));
        }
        Ok(Self {
            minutes: parse_field(parts[0], 0, 59)?,
            hours: parse_field(parts[1], 0, 23)?,
            days: parse_field(parts[2], 1, 31)?,
            months: parse_field(parts[3], 1, 12)?,
            weekdays: parse_field(parts[4], 0, 7)?,
            either_day: !parts[2].starts_with('*') && !parts[4].starts_with('*'),
        })
    }

    /// 计算严格晚于 `from_ms` 的下一次触发时间戳（毫秒）。
    pub fn next_match_ms(&self, from_ms: i64) -> Option<i64> {
        let base = Local.timestamp_millis_opt(from_ms).single()?;
        // 向前对齐到下一整分钟
        let mut cursor: DateTime<Local> = base
            .with_second(0)?
            .with_nanosecond(0)?
            + ChronoDuration::minutes(1);

        // 最多向后扫描 4 年（覆盖闰年）
        let max_iters = 4 * 366 * 24 * 60;
        for _ in 0..max_iters {
            if !self.months.contains(&cursor.month()) {
                cursor += ChronoDuration::days(1);
                cursor = cursor.with_hour(0)?.with_minute(0)?;
                continue;
            }
            if !self.matches_day(&cursor) {
                cursor += ChronoDuration::days(1);
                cursor = cursor.with_hour(0)?.with_minute(0)?;
                continue;
            }
            if !self.hours.contains(&cursor.hour()) {
                cursor += ChronoDuration::hours(1);
                cursor = cursor.with_minute(0)?;
                continue;
            }
            if self.minutes.contains(&cursor.minute()) {
                return Some(cursor.timestamp_millis());
            }
            cursor += ChronoDuration::minutes(1);
        }
        None
    }

    fn matches_day(&self, dt: &DateTime<Local>) -> bool {
        let dom = self.days.contains(&dt.day());
        let dow_num = dt.weekday().num_days_from_sunday(); // 0=Sun..6=Sat
        let dow = self.weekdays.contains(&dow_num)
            || (dow_num == 0 && self.weekdays.contains(&7));
        if self.either_day {
            dom || dow
        } else {
            dom && dow
        }
    }
}

fn parse_field(raw: &str, min: u32, max: u32) -> Result<BTreeSet<u32>, String> {
    let mut set = BTreeSet::new();
    for segment in raw.split(',') {
        let seg = segment.trim();
        let (range_part, step) = match seg.split_once('/') {
            Some((lhs, rhs)) => {
                let s: u32 = rhs
                    .parse()
                    .ok()
                    .filter(|&v| v > 0)
                    .ok_or_else(|| format!("非法 Cron 步长：{seg}"))?;
                (lhs, s)
            }
            None => (seg, 1),
        };
        let (start, end) = if range_part == "*" {
            (min, max)
        } else if let Some((a, b)) = range_part.split_once('-') {
            let sa: u32 = a.parse().map_err(|_| format!("非法 Cron 起始值：{seg}"))?;
            let eb: u32 = b.parse().map_err(|_| format!("非法 Cron 结束值：{seg}"))?;
            (sa, eb)
        } else {
            let v: u32 = range_part
                .parse()
                .map_err(|_| format!("非法 Cron 数值：{seg}"))?;
            if seg.contains('/') {
                (v, max)
            } else {
                (v, v)
            }
        };
        if start < min || end > max || start > end {
            return Err(format!("Cron 值越界 [{min}..{max}]：{seg}"));
        }
        let mut cur = start;
        while cur <= end {
            set.insert(cur);
            cur += step;
        }
    }
    if set.is_empty() {
        return Err(format!("Cron 字段为空：{raw}"));
    }
    Ok(set)
}

/// 自动化任务持久化仓库（`<data_dir>/automations.json`），支持 Cron / 固定间隔 / 手动触发与到期扫描。
#[derive(Clone)]
pub struct AutomationStore {
    file_path: PathBuf,
    tasks: Arc<Mutex<Vec<AutomationTask>>>,
}

impl AutomationStore {
    pub fn open(file_path: impl Into<PathBuf>) -> Self {
        let file_path = file_path.into();
        let list: Vec<AutomationTask> = fs::read_to_string(&file_path)
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default();
        Self {
            file_path,
            tasks: Arc::new(Mutex::new(list)),
        }
    }

    pub fn list(&self) -> Vec<AutomationTask> {
        self.tasks.lock().expect("automation lock poisoned").clone()
    }

    pub fn get(&self, id: &str) -> Option<AutomationTask> {
        self.tasks
            .lock()
            .expect("automation lock poisoned")
            .iter()
            .find(|t| t.id == id)
            .cloned()
    }

    pub fn upsert(&self, mut task: AutomationTask) -> Result<AutomationTask, String> {
        let now = now_epoch_ms();
        if task.created_at == 0 {
            task.created_at = now;
        }
        task.next_run_at = compute_next_run(&task, now)?;

        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(existing) = guard.iter_mut().find(|t| t.id == task.id) {
            *existing = task.clone();
        } else {
            guard.push(task.clone());
        }
        persist(&self.file_path, &guard)?;
        Ok(task)
    }

    pub fn delete(&self, id: &str) -> Result<bool, String> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let before = guard.len();
        guard.retain(|t| t.id != id);
        if guard.len() != before {
            persist(&self.file_path, &guard)?;
            return Ok(true);
        }
        Ok(false)
    }

    /// 扫描并原子推进所有到期的定时自动化任务，返回本次需要派发执行的任务快照列表。
    pub fn claim_due(&self, now_ms: i64) -> Vec<AutomationTask> {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        let mut due = Vec::new();
        let mut dirty = false;

        for task in guard.iter_mut() {
            if !task.enabled {
                continue;
            }
            let Some(next) = task.next_run_at else {
                continue;
            };
            if next <= now_ms {
                task.last_run_at = Some(now_ms);
                task.next_run_at = compute_next_run(task, now_ms).ok().flatten();
                due.push(task.clone());
                dirty = true;
            }
        }
        if dirty {
            let _ = persist(&self.file_path, &guard);
        }
        due
    }

    pub fn record_outcome(&self, id: &str, error: Option<String>) {
        let mut guard = self.tasks.lock().expect("automation lock poisoned");
        if let Some(task) = guard.iter_mut().find(|t| t.id == id) {
            task.last_run_at = Some(now_epoch_ms());
            task.last_error = error;
            let _ = persist(&self.file_path, &guard);
        }
    }
}

fn compute_next_run(task: &AutomationTask, from_ms: i64) -> Result<Option<i64>, String> {
    if !task.enabled {
        return Ok(None);
    }
    match task.trigger_kind {
        AutomationTriggerKind::Cron => {
            if task.cron_expr.trim().is_empty() {
                return Err("Cron 触发器缺少 cronExpr 表达式。".to_string());
            }
            let expr = CronExpr::parse(&task.cron_expr)?;
            Ok(expr.next_match_ms(from_ms))
        }
        AutomationTriggerKind::Interval => {
            let sec = task.interval_sec.max(10);
            Ok(Some(from_ms + (sec as i64) * 1000))
        }
        AutomationTriggerKind::Manual | AutomationTriggerKind::OnTurnComplete => Ok(None),
    }
}

fn persist(path: &Path, tasks: &[AutomationTask]) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let json = serde_json::to_string_pretty(tasks).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

fn now_epoch_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

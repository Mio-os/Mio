use chrono::{DateTime, FixedOffset, Local, Utc};
use rand::Rng;
use regex::Regex;
use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::sync::LazyLock;

static MACRO_REMAINING_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"\{\{\s*([a-zA-Z_][a-zA-Z0-9_]*)\s*\}\}").unwrap());
static LEGACY_TRIM_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"[ \t]*\r?\n?[ \t]*\{\{trim\}\}[ \t]*\r?\n?[ \t]*").unwrap());
static UTC_OFFSET_RE: LazyLock<Regex> =
    LazyLock::new(|| Regex::new(r"^UTC([+-]\d+)$").unwrap());

#[derive(Debug, Clone)]
pub struct MacroChatMessage {
    pub role: String,
    pub content: String,
}

/// 宏求值上下文（对齐 JVM `TavernMacroResolver` + `MacroEnv`）。
#[derive(Debug, Clone)]
pub struct MacroContext {
    pub char_name: String,
    pub user_name: String,
    pub persona: String,
    pub description: String,
    pub personality: String,
    pub scenario: String,
    pub mes_examples_raw: String,
    pub model: String,
    pub input: String,
    pub max_context: i32,
    pub max_response: i32,
    pub chat_id: String,
    pub tool_names: BTreeSet<String>,
    pub extra_macros: BTreeMap<String, String>,
    pub now_millis: Option<i64>,
    pub chat_messages: Vec<MacroChatMessage>,
    pub local_vars: HashMap<String, String>,
    pub global_vars: HashMap<String, String>,
}

impl Default for MacroContext {
    fn default() -> Self {
        Self {
            char_name: String::new(),
            user_name: "User".to_string(),
            persona: String::new(),
            description: String::new(),
            personality: String::new(),
            scenario: String::new(),
            mes_examples_raw: String::new(),
            model: String::new(),
            input: String::new(),
            max_context: crate::DEFAULT_CONTEXT_WINDOW_TOKENS,
            max_response: 4096,
            chat_id: String::new(),
            tool_names: BTreeSet::new(),
            extra_macros: BTreeMap::new(),
            now_millis: None,
            chat_messages: Vec::new(),
            local_vars: HashMap::new(),
            global_vars: HashMap::new(),
        }
    }
}

/// 纯 Rust 递归宏引擎：支持 ST 核心/时间/聊天/变量/条件/骰子/工具门禁 `{{hasTool::name}}` 与动态扩展宏。
pub struct MacroEngine {
    pub ctx: MacroContext,
}

impl MacroEngine {
    pub fn new(mut ctx: MacroContext) -> Self {
        // 统一将 tool_names 规范为小写，实现大小写不敏感的 {{hasTool::name}}
        ctx.tool_names = ctx
            .tool_names
            .into_iter()
            .map(|t| t.trim().to_ascii_lowercase())
            .filter(|t| !t.is_empty())
            .collect();
        // 统一 extra_macros 键为小写副本以便查找
        let lowered: BTreeMap<String, String> = ctx
            .extra_macros
            .iter()
            .map(|(k, v)| (k.to_ascii_lowercase(), v.clone()))
            .collect();
        ctx.extra_macros = lowered;
        Self { ctx }
    }

    pub fn feed_chat(&mut self, messages: Vec<MacroChatMessage>) {
        self.ctx.chat_messages = messages;
    }

    /// 求值字符串中的全部 `{{...}}` 宏（支持嵌套宏、跨消息变量表与后置 `{{trim}}` 吞换行）。
    pub fn apply(&mut self, text: &str) -> String {
        if !text.contains("{{") {
            return text.to_string();
        }
        let evaluated = self.eval_str(text, 0);
        if evaluated.contains("{{trim}}") {
            LEGACY_TRIM_RE.replace_all(&evaluated, "").into_owned()
        } else {
            evaluated
        }
    }

    /// 扫描未解析的残留宏名（供调试/测试校验）。
    pub fn find_unresolved(text: &str) -> Vec<String> {
        let mut set = BTreeSet::new();
        for cap in MACRO_REMAINING_RE.captures_iter(text) {
            if let Some(m) = cap.get(1) {
                set.insert(m.as_str().to_string());
            }
        }
        set.into_iter().collect()
    }

    fn eval_str(&mut self, input: &str, depth: usize) -> String {
        if depth > 16 || !input.contains("{{") {
            return input.to_string();
        }
        let bytes = input.as_bytes();
        let mut out = String::with_capacity(input.len());
        let mut i = 0;

        while i < bytes.len() {
            if i + 1 < bytes.len() && bytes[i] == b'{' && bytes[i + 1] == b'{' {
                if let Some(close_pos) = find_matching_close(input, i) {
                    let inner = &input[i + 2..close_pos];
                    let trimmed = inner.trim();

                    // 支持块级 {{if cond}}...{{else}}...{{/if}}
                    if let Some(cond_raw) = strip_if_header(trimmed) {
                        if let Some((block_end, then_branch, else_branch)) =
                            parse_if_block(input, close_pos + 2)
                        {
                            let cond_val = self.eval_str(cond_raw, depth + 1);
                            let chosen = if is_truthy(&cond_val) {
                                then_branch
                            } else {
                                else_branch.unwrap_or("")
                            };
                            let rendered = self.eval_str(chosen, depth + 1);
                            out.push_str(&rendered);
                            i = block_end;
                            continue;
                        }
                    }

                    // 惰性求值行内 {{if::cond::then::else}}：按顶层 `::` 切分后仅求值命中分支，避免未命中分支触发副作用（如 setvar）
                    if let Some((cond_raw, then_raw, else_raw)) = split_inline_if_lazy(trimmed) {
                        let cond_val = self.eval_str(cond_raw, depth + 1);
                        let chosen = if is_truthy(&cond_val) {
                            then_raw
                        } else {
                            else_raw.unwrap_or("")
                        };
                        let rendered = self.eval_str(chosen, depth + 1);
                        out.push_str(&rendered);
                        i = close_pos + 2;
                        continue;
                    }

                    // 先递归求值内部嵌套宏（如 {{if::{{hasTool::todo_write}}::...}}）
                    let resolved_inner = if inner.contains("{{") {
                        self.eval_str(inner, depth + 1)
                    } else {
                        inner.to_string()
                    };
                    if let Some(replaced) = self.eval_single_macro(&resolved_inner, i) {
                        out.push_str(&replaced);
                    } else {
                        out.push_str("{{");
                        out.push_str(&resolved_inner);
                        out.push_str("}}");
                    }
                    i = close_pos + 2;
                    continue;
                }
            }
            let ch = input[i..].chars().next().unwrap();
            out.push(ch);
            i += ch.len_utf8();
        }
        out
    }

    fn eval_single_macro(&mut self, raw: &str, offset: usize) -> Option<String> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return None;
        }
        if trimmed.starts_with("//") {
            return Some(String::new());
        }

        // 支持 `name::arg1::arg2` 与 `roll 1d20` / `space 3` 两种常见形态
        let (name_raw, args): (&str, Vec<&str>) = if let Some((head, rest)) = trimmed.split_once("::")
        {
            (head.trim(), rest.split("::").collect())
        } else if let Some((head, rest)) = trimmed.split_once(char::is_whitespace) {
            let h = head.trim();
            if matches!(
                h.to_ascii_lowercase().as_str(),
                "roll" | "space" | "newline" | "comment" | "reverse"
            ) {
                (h, vec![rest.trim()])
            } else {
                (trimmed, Vec::new())
            }
        } else {
            (trimmed, Vec::new())
        };

        let name = name_raw.to_ascii_lowercase();
        match name.as_str() {
            // ── 角色 / 用户 / 模型 / 环境宏 ──
            "char" => Some(self.ctx.char_name.clone()),
            "user" => Some(self.ctx.user_name.clone()),
            "persona" => Some(self.ctx.persona.clone()),
            "description" => Some(self.ctx.description.clone()),
            "personality" => Some(self.ctx.personality.clone()),
            "scenario" => Some(self.ctx.scenario.clone()),
            "mesexamplesraw" | "mes_examples" | "mesexamples" => {
                Some(self.ctx.mes_examples_raw.clone())
            }
            "model" => Some(self.ctx.model.clone()),
            "input" => Some(self.ctx.input.clone()),
            "maxcontext" | "maxcontexttokens" => Some(self.ctx.max_context.to_string()),
            "maxresponse" | "maxresponsetokens" => Some(self.ctx.max_response.to_string()),
            "maxprompt" | "maxprompttokens" => {
                Some((self.ctx.max_context - self.ctx.max_response).to_string())
            }

            // ── 核心控制与工具门禁宏 ──
            "noop" | "comment" | "banned" => Some(String::new()),
            "trim" => Some("{{trim}}".to_string()),
            "space" => {
                let n = args
                    .first()
                    .and_then(|s| s.trim().parse::<usize>().ok())
                    .unwrap_or(1)
                    .min(1024);
                Some(" ".repeat(n))
            }
            "newline" => {
                let n = args
                    .first()
                    .and_then(|s| s.trim().parse::<usize>().ok())
                    .unwrap_or(1)
                    .min(1024);
                Some("\n".repeat(n))
            }
            "reverse" => {
                let s = args.first().copied().unwrap_or("");
                Some(s.chars().rev().collect())
            }
            "hastool" | "hastoolname" => {
                let tool = args.first().copied().unwrap_or("").trim().to_ascii_lowercase();
                if !tool.is_empty() && self.ctx.tool_names.contains(&tool) {
                    Some("true".to_string())
                } else {
                    Some(String::new())
                }
            }
            "if" if !args.is_empty() => {
                let cond = args[0];
                let then_v = args.get(1).copied().unwrap_or("");
                let else_v = args.get(2).copied().unwrap_or("");
                if is_truthy(cond) {
                    Some(then_v.to_string())
                } else {
                    Some(else_v.to_string())
                }
            }
            "roll" => {
                let formula = args.first().copied().unwrap_or("").trim();
                Some(roll_dice(formula))
            }
            "random" => {
                let items = split_random_list(&args);
                if items.is_empty() {
                    Some(String::new())
                } else {
                    let idx = rand::rng().random_range(0..items.len());
                    Some(items[idx].clone())
                }
            }
            "pick" => {
                let items = split_random_list(&args);
                if items.is_empty() {
                    Some(String::new())
                } else {
                    let seed = deterministic_hash(&format!("{}:{}", self.ctx.chat_id, offset));
                    let idx = (seed as usize) % items.len();
                    Some(items[idx].clone())
                }
            }

            // ── 变量宏（跨消息共享状态）──
            "setvar" => {
                let k = args.first().copied().unwrap_or("").trim();
                let v = args.get(1).copied().unwrap_or("");
                if !k.is_empty() {
                    self.ctx.local_vars.insert(k.to_string(), v.to_string());
                }
                Some(String::new())
            }
            "getvar" => {
                let k = args.first().copied().unwrap_or("").trim();
                Some(self.ctx.local_vars.get(k).cloned().unwrap_or_default())
            }
            "addvar" => {
                let k = args.first().copied().unwrap_or("").trim();
                let inc = args.get(1).copied().unwrap_or("");
                if !k.is_empty() {
                    let cur = self.ctx.local_vars.get(k).cloned().unwrap_or_default();
                    let next = match (cur.trim().parse::<f64>(), inc.trim().parse::<f64>()) {
                        (Ok(a), Ok(b)) => format_number(a + b),
                        _ => format!("{cur}{inc}"),
                    };
                    self.ctx.local_vars.insert(k.to_string(), next);
                }
                Some(String::new())
            }
            "setglobalvar" => {
                let k = args.first().copied().unwrap_or("").trim();
                let v = args.get(1).copied().unwrap_or("");
                if !k.is_empty() {
                    self.ctx.global_vars.insert(k.to_string(), v.to_string());
                }
                Some(String::new())
            }
            "getglobalvar" => {
                let k = args.first().copied().unwrap_or("").trim();
                Some(self.ctx.global_vars.get(k).cloned().unwrap_or_default())
            }

            // ── 聊天历史宏 ──
            "lastmessage" => Some(
                self.ctx
                    .chat_messages
                    .last()
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "lastmessageid" => Some(if self.ctx.chat_messages.is_empty() {
                String::new()
            } else {
                (self.ctx.chat_messages.len() - 1).to_string()
            }),
            "lastusermessage" => Some(
                self.ctx
                    .chat_messages
                    .iter()
                    .rev()
                    .find(|m| m.role == "user")
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "lastcharmessage" => Some(
                self.ctx
                    .chat_messages
                    .iter()
                    .rev()
                    .find(|m| m.role == "assistant")
                    .map(|m| m.content.clone())
                    .unwrap_or_default(),
            ),
            "allchatrange" => Some(if self.ctx.chat_messages.is_empty() {
                String::new()
            } else {
                format!("0-{}", self.ctx.chat_messages.len() - 1)
            }),

            // ── 时间宏 ──
            "time" => Some(format_time(self.ctx.now_millis, args.first().copied())),
            "date" => Some(format_local(self.ctx.now_millis, "%B %-d, %Y")),
            "weekday" => Some(format_local(self.ctx.now_millis, "%A")),
            "isotime" => Some(format_local(self.ctx.now_millis, "%H:%M")),
            "isodate" => Some(format_local(self.ctx.now_millis, "%Y-%m-%d")),

            // ── 动态扩展宏（记忆 / 画像 / 技能 / 工作区环境 / 插件注册宏）──
            other => {
                if let Some(val) = self.ctx.extra_macros.get(other) {
                    Some(val.clone())
                } else if matches!(
                    other,
                    "memory_global"
                        | "memory_workspace"
                        | "profile_global"
                        | "profile_workspace"
                        | "executionenvironment"
                        | "project_instructions"
                        | "skill"
                        | "skills"
                        | "story_memory"
                        | "knowledge_retrieval"
                ) {
                    // 已注册但当前为空的内置槽位宏自动塌空，不泄漏字面花括号
                    Some(String::new())
                } else {
                    None
                }
            }
        }
    }
}

fn find_matching_close(s: &str, start: usize) -> Option<usize> {
    let bytes = s.as_bytes();
    let mut depth = 0usize;
    let mut i = start;
    while i + 1 < bytes.len() {
        if bytes[i] == b'{' && bytes[i + 1] == b'{' {
            depth += 1;
            i += 2;
        } else if bytes[i] == b'}' && bytes[i + 1] == b'}' {
            depth -= 1;
            if depth == 0 {
                return Some(i);
            }
            i += 2;
        } else {
            i += 1;
        }
    }
    None
}

fn strip_if_header(trimmed: &str) -> Option<&str> {
    let rest = trimmed
        .strip_prefix("if")
        .or_else(|| trimmed.strip_prefix("IF"))?;
    let first = rest.chars().next()?;
    if first.is_whitespace() {
        Some(rest.trim())
    } else {
        None
    }
}

fn parse_if_block(input: &str, after_open: usize) -> Option<(usize, &str, Option<&str>)> {
    let bytes = input.as_bytes();
    let mut i = after_open;
    let mut nesting = 1usize;
    let mut else_pos: Option<(usize, usize)> = None;

    while i + 1 < bytes.len() {
        if bytes[i] == b'{' && bytes[i + 1] == b'{' {
            if let Some(close) = find_matching_close(input, i) {
                let tag = input[i + 2..close].trim();
                let lower = tag.to_ascii_lowercase();
                if strip_if_header(tag).is_some() {
                    nesting += 1;
                } else if lower == "else" && nesting == 1 && else_pos.is_none() {
                    else_pos = Some((i, close + 2));
                } else if lower == "/if" {
                    nesting -= 1;
                    if nesting == 0 {
                        return match else_pos {
                            Some((e_start, e_end)) => Some((
                                close + 2,
                                &input[after_open..e_start],
                                Some(&input[e_end..i]),
                            )),
                            None => Some((close + 2, &input[after_open..i], None)),
                        };
                    }
                }
                i = close + 2;
                continue;
            }
        }
        i += 1;
    }
    None
}

fn is_truthy(val: &str) -> bool {
    let t = val.trim();
    !t.is_empty() && !t.eq_ignore_ascii_case("false") && t != "0"
}

fn split_random_list(args: &[&str]) -> Vec<String> {
    if args.len() == 1 {
        let single = args[0];
        if single.contains("::") {
            return single.split("::").map(|s| s.trim().to_string()).collect();
        }
        return single
            .replace("\\,", "\u{FFFD}COMMA\u{FFFD}")
            .split(',')
            .map(|s| s.trim().replace("\u{FFFD}COMMA\u{FFFD}", ","))
            .filter(|s| !s.is_empty())
            .collect();
    }
    args.iter().map(|s| s.trim().to_string()).collect()
}

fn roll_dice(formula: &str) -> String {
    let f = formula.trim().to_ascii_lowercase();
    if f.is_empty() {
        return String::new();
    }
    let normalized = if f.chars().all(|c| c.is_ascii_digit()) {
        format!("1d{f}")
    } else {
        f
    };
    let Some((count_s, rest)) = normalized.split_once('d') else {
        return String::new();
    };
    let count: u32 = if count_s.is_empty() {
        1
    } else {
        match count_s.parse() {
            Ok(v) if (1..=100).contains(&v) => v,
            _ => return String::new(),
        }
    };
    let (sides_s, modifier): (&str, i64) = if let Some((s, m)) = rest.split_once('+') {
        (s, m.parse().unwrap_or(0))
    } else if let Some((s, m)) = rest.split_once('-') {
        (s, -m.parse::<i64>().unwrap_or(0))
    } else {
        (rest, 0)
    };
    let Ok(sides) = sides_s.parse::<u32>() else {
        return String::new();
    };
    if !(1..=10_000).contains(&sides) {
        return String::new();
    }
    let mut rng = rand::rng();
    let mut total: i64 = modifier;
    for _ in 0..count {
        total += rng.random_range(1..=sides) as i64;
    }
    total.to_string()
}

fn format_number(n: f64) -> String {
    if (n - n.round()).abs() < 1e-9 {
        format!("{}", n.round() as i64)
    } else {
        format!("{n}")
    }
}

fn deterministic_hash(s: &str) -> u64 {
    let mut hash: u64 = 14695981039346656037;
    for b in s.as_bytes() {
        hash ^= *b as u64;
        hash = hash.wrapping_mul(1099511628211);
    }
    hash
}

fn format_local(now_millis: Option<i64>, fmt: &str) -> String {
    let dt: DateTime<Local> = match now_millis {
        Some(ms) => DateTime::from_timestamp_millis(ms)
            .map(|u| u.with_timezone(&Local))
            .unwrap_or_else(Local::now),
        None => Local::now(),
    };
    dt.format(fmt).to_string()
}

fn format_time(now_millis: Option<i64>, offset_arg: Option<&str>) -> String {
    if let Some(spec) = offset_arg.map(str::trim).filter(|s| !s.is_empty()) {
        if let Some(cap) = UTC_OFFSET_RE.captures(spec) {
            if let Ok(hours) = cap[1].parse::<i32>() {
                if let Some(offset) = FixedOffset::east_opt(hours * 3600) {
                    let utc = now_millis
                        .and_then(DateTime::<Utc>::from_timestamp_millis)
                        .unwrap_or_else(Utc::now);
                    return utc.with_timezone(&offset).format("%-I:%M %p").to_string();
                }
            }
        }
    }
    format_local(now_millis, "%-I:%M %p")
}

/// 顶层 `::` 惰性切分器：专用于 `{{if::cond::then::else}}`，尊重嵌套 `{{...}}` 深度，
/// 仅识别以 `if::` 开头的行内条件宏，确保未命中分支完全不被求值。
fn split_inline_if_lazy(trimmed: &str) -> Option<(&str, &str, Option<&str>)> {
    let bytes = trimmed.as_bytes();
    if bytes.len() < 4 || !bytes[..2].eq_ignore_ascii_case(b"if") || &bytes[2..4] != b"::" {
        return None;
    }
    let rest = &trimmed[4..];
    let rbytes = rest.as_bytes();
    let mut depth = 0usize;
    let mut splits: Vec<usize> = Vec::new();
    let mut i = 0usize;
    while i + 1 < rbytes.len() {
        if rbytes[i] == b'{' && rbytes[i + 1] == b'{' {
            depth += 1;
            i += 2;
            continue;
        }
        if rbytes[i] == b'}' && rbytes[i + 1] == b'}' && depth > 0 {
            depth -= 1;
            i += 2;
            continue;
        }
        if depth == 0 && rbytes[i] == b':' && rbytes[i + 1] == b':' {
            splits.push(i);
            i += 2;
            continue;
        }
        i += 1;
    }
    match splits.as_slice() {
        [] => None,
        [s1] => Some((&rest[..*s1], &rest[*s1 + 2..], None)),
        [s1, s2, ..] => Some((&rest[..*s1], &rest[*s1 + 2..*s2], Some(&rest[*s2 + 2..]))),
    }
}

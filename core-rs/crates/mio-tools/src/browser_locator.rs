//! Playwright 风格浏览器语义定位器（1:1 对齐 JVM `core/browser-core/resources/browser/browser-use.js`）：
//! - 支持 `text` / `role` / `label` / `placeholder` / `css`、`exact`（默认忽略大小写子串）、`index` 与 `within`；
//! - 命中时给目标元素写入临时唯一标记 `[data-mio-loc="..."]`，使后续 `click`/`fill` 仍走真实可信 CDP 鼠标与 React 安全输入；
//! - 未命中时返回页面中最相近的前 5 个可见交互元素候选，避免模型盲猜选择器。

use crate::registry::arg_str;
use serde::Deserialize;
use serde_json::{Map, Value};
use uuid::Uuid;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ParsedLocator {
    pub by: String,
    pub value: String,
    pub role: Option<String>,
    pub exact: bool,
    pub index: usize,
    pub within: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ActTarget {
    DirectCss(String),
    Semantic(ParsedLocator),
    Missing,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LocatorEvalOutcome {
    pub ok: bool,
    #[serde(default)]
    pub selector: String,
    #[serde(default)]
    pub match_count: usize,
    #[serde(default)]
    pub reason: String,
    #[serde(default)]
    pub candidates: Vec<String>,
}

/// 解析 `browser_act` 的 `locator` 或 `target`/`selector` 参数。
/// 纯 `css` 且无 `index`/`within` 走零额外往返直连路径；其余语义定位走真实 DOM 定位脚本。
pub fn extract_act_target(args: &Map<String, Value>) -> ActTarget {
    if let Some(loc) = args.get("locator").and_then(Value::as_object) {
        let by = loc
            .get("by")
            .and_then(Value::as_str)
            .unwrap_or("css")
            .trim()
            .to_ascii_lowercase();
        let value = loc
            .get("value")
            .and_then(Value::as_str)
            .unwrap_or("")
            .trim()
            .to_string();
        let role = loc
            .get("role")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.to_ascii_lowercase());
        let exact = loc.get("exact").and_then(Value::as_bool).unwrap_or(false);
        let index = loc
            .get("index")
            .and_then(Value::as_u64)
            .map(|v| v as usize)
            .unwrap_or(0);
        let within = loc
            .get("within")
            .and_then(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(ToOwned::to_owned);

        if value.is_empty() && !(by == "role" && role.is_some()) {
            return ActTarget::Missing;
        }
        if by == "css" && index == 0 && within.is_none() {
            return ActTarget::DirectCss(value);
        }
        return ActTarget::Semantic(ParsedLocator {
            by,
            value,
            role,
            exact,
            index,
            within,
        });
    }
    match arg_str(args, "target").or_else(|| arg_str(args, "selector")) {
        Some(sel) => ActTarget::DirectCss(sel.to_string()),
        None => ActTarget::Missing,
    }
}

pub fn new_locator_marker() -> String {
    format!("ml_{}", &Uuid::new_v4().simple().to_string()[..10])
}

/// 生成在页面主世界运行的 Playwright 风格语义定位脚本，返回 `LocatorEvalOutcome` JSON 字符串。
pub fn build_resolve_locator_js(loc: &ParsedLocator, marker_id: &str) -> String {
    let by_j = serde_json::to_string(&loc.by).unwrap_or_else(|_| "\"text\"".into());
    let val_j = serde_json::to_string(&loc.value).unwrap_or_else(|_| "\"\"".into());
    let role_j = serde_json::to_string(loc.role.as_deref().unwrap_or("")).unwrap_or_else(|_| "\"\"".into());
    let within_j = serde_json::to_string(loc.within.as_deref().unwrap_or("")).unwrap_or_else(|_| "\"\"".into());
    let marker_j = serde_json::to_string(marker_id).unwrap_or_else(|_| "\"ml_0\"".into());
    let exact = if loc.exact { "true" } else { "false" };
    let index = loc.index;

    format!(
        r#"(function(){{
  const by = {by_j};
  const needle = {val_j};
  const wantRole = {role_j};
  const within = {within_j};
  const exact = {exact};
  const idx = {index};
  const marker = {marker_j};
  const INTERACTIVE = 'a[href],button,input,textarea,select,summary,[role],[onclick],[tabindex]:not([tabindex="-1"])';

  function norm(s) {{ return String(s || '').replace(/\s+/g, ' ').trim(); }}
  function visible(el) {{
    if (!el || !el.getBoundingClientRect) return false;
    const st = getComputedStyle(el);
    if (st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }}
  function matches(cand, target) {{
    const a = norm(cand).toLowerCase();
    const b = norm(target).toLowerCase();
    if (!b) return true;
    return exact ? a === b : a.includes(b);
  }}
  function labelText(el) {{
    const aria = el.getAttribute && el.getAttribute('aria-label');
    if (aria) return norm(aria);
    const labelledBy = el.getAttribute && el.getAttribute('aria-labelledby');
    if (labelledBy) {{
      const txt = labelledBy.split(/\s+/).map(id => document.getElementById(id)?.innerText || '').join(' ');
      if (norm(txt)) return norm(txt);
    }}
    if (el.id) {{
      const lb = document.querySelector('label[for="' + CSS.escape(el.id) + '"]');
      if (lb && norm(lb.innerText)) return norm(lb.innerText);
    }}
    const wrap = el.closest && el.closest('label');
    if (wrap && norm(wrap.innerText)) return norm(wrap.innerText);
    return norm(el.getAttribute?.('title') || '');
  }}
  function elemName(el) {{
    const lb = labelText(el);
    if (lb) return lb;
    const ph = el.getAttribute && el.getAttribute('placeholder');
    if (ph) return norm(ph);
    if (el.tagName === 'INPUT' && (el.type === 'submit' || el.type === 'button')) return norm(el.value);
    return norm(el.innerText || el.textContent || '');
  }}
  function implicitRole(el) {{
    const explicit = (el.getAttribute && el.getAttribute('role') || '').trim().toLowerCase();
    if (explicit) return explicit;
    const tag = (el.tagName || '').toLowerCase();
    if (tag === 'a' && el.hasAttribute('href')) return 'link';
    if (tag === 'button') return 'button';
    if (tag === 'textarea') return 'textbox';
    if (tag === 'select') return 'combobox';
    if (tag === 'input') {{
      const t = (el.type || 'text').toLowerCase();
      if (t === 'button' || t === 'submit' || t === 'reset') return 'button';
      if (t === 'checkbox') return 'checkbox';
      if (t === 'radio') return 'radio';
      return 'textbox';
    }}
    return tag;
  }}

  let root = document;
  if (within) {{
    try {{
      const sc = document.querySelector(within);
      if (!sc) {{
        return JSON.stringify({{ ok: false, matchCount: 0, reason: 'within 容器选择器未匹配任何元素: ' + within, candidates: [] }});
      }}
      root = sc;
    }} catch (e) {{
      return JSON.stringify({{ ok: false, matchCount: 0, reason: 'within 容器选择器语法无效: ' + e.message, candidates: [] }});
    }}
  }}

  let list = [];
  if (by === 'css') {{
    try {{ list = Array.from(root.querySelectorAll(needle)).filter(visible); }} catch (e) {{
      return JSON.stringify({{ ok: false, matchCount: 0, reason: 'CSS 选择器语法无效: ' + e.message, candidates: [] }});
    }}
  }} else if (by === 'role') {{
    list = Array.from(root.querySelectorAll(INTERACTIVE)).filter(el => {{
      if (!visible(el)) return false;
      const r = implicitRole(el);
      const roleOk = !wantRole || r === wantRole;
      return roleOk && matches(elemName(el), needle);
    }});
  }} else if (by === 'label') {{
    list = Array.from(root.querySelectorAll(INTERACTIVE)).filter(el => visible(el) && matches(labelText(el), needle));
  }} else if (by === 'placeholder') {{
    list = Array.from(root.querySelectorAll('input,textarea,[placeholder]')).filter(el => {{
      const ph = el.getAttribute && el.getAttribute('placeholder') || '';
      return visible(el) && ph && matches(ph, needle);
    }});
  }} else {{
    const controls = Array.from(root.querySelectorAll(INTERACTIVE)).filter(el => visible(el) && matches(elemName(el), needle));
    if (controls.length) {{
      list = controls;
    }} else {{
      const all = Array.from(root.querySelectorAll('a,button,label,span,div,p,li,h1,h2,h3,h4,h5,h6,td,th'))
        .filter(el => visible(el) && matches(el.innerText || el.textContent, needle));
      list = all.filter(el => !all.some(o => o !== el && el.contains(o)));
    }}
  }}

  if (list.length > idx) {{
    document.querySelectorAll('[data-mio-loc]').forEach(n => n.removeAttribute('data-mio-loc'));
    const chosen = list[idx];
    chosen.setAttribute('data-mio-loc', marker);
    return JSON.stringify({{
      ok: true,
      selector: '[data-mio-loc="' + marker + '"]',
      matchCount: list.length,
      reason: ''
    }});
  }}

  const tokens = norm(needle).toLowerCase().split(/\s+/).filter(Boolean);
  const scored = [];
  const seen = new Set();
  for (const el of Array.from(root.querySelectorAll(INTERACTIVE))) {{
    if (!visible(el)) continue;
    const nm = elemName(el).slice(0, 60);
    if (!nm) continue;
    const key = implicitRole(el) + '|' + nm;
    if (seen.has(key)) continue;
    seen.add(key);
    const low = nm.toLowerCase();
    let score = 0;
    for (const tk of tokens) {{ if (low.includes(tk)) score += 2; }}
    scored.push({{ score, text: '[' + implicitRole(el) + '] "' + nm + '"' }});
  }}
  scored.sort((a, b) => b.score - a.score);
  const candidates = scored.slice(0, 5).map(s => s.text);
  const reason = list.length > 0
    ? '仅找到 ' + list.length + ' 个匹配项，但请求的 index=' + idx + ' 越界'
    : '未找到匹配元素';
  return JSON.stringify({{ ok: false, matchCount: list.length, reason, candidates }});
}})()"#
    )
}

pub fn parse_locator_outcome(raw: &str) -> Option<LocatorEvalOutcome> {
    serde_json::from_str::<LocatorEvalOutcome>(raw.trim()).ok()
}

pub fn format_locator_miss(loc: &ParsedLocator, outcome: &LocatorEvalOutcome) -> String {
    let mut msg = if loc.by == "role" {
        format!(
            "{}（by=role, role={}, value={:?}）。",
            outcome.reason,
            loc.role.as_deref().unwrap_or("*"),
            loc.value
        )
    } else {
        format!(
            "{}（by={}, value={:?}）。",
            outcome.reason, loc.by, loc.value
        )
    };
    if !outcome.candidates.is_empty() {
        msg.push_str("\n页面可见可交互候选：\n");
        for (i, c) in outcome.candidates.iter().enumerate() {
            msg.push_str(&format!("{}. {c}\n", i + 1));
        }
    }
    msg.trim_end().to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn extracts_direct_css_fast_path_and_semantic_text_locator() {
        let css_args: Map<String, Value> = serde_json::from_value(json!({
            "action": "click",
            "locator": { "by": "css", "value": "#btn" }
        }))
        .unwrap();
        assert_eq!(
            extract_act_target(&css_args),
            ActTarget::DirectCss("#btn".into())
        );

        let text_args: Map<String, Value> = serde_json::from_value(json!({
            "action": "click",
            "locator": { "by": "text", "value": "Learn more", "exact": false, "index": 1 }
        }))
        .unwrap();
        assert_eq!(
            extract_act_target(&text_args),
            ActTarget::Semantic(ParsedLocator {
                by: "text".into(),
                value: "Learn more".into(),
                role: None,
                exact: false,
                index: 1,
                within: None,
            })
        );
    }

    #[test]
    fn formats_actionable_miss_with_candidates() {
        let loc = ParsedLocator {
            by: "text".into(),
            value: "Learn more".into(),
            role: None,
            exact: false,
            index: 0,
            within: None,
        };
        let out = LocatorEvalOutcome {
            ok: false,
            selector: String::new(),
            match_count: 0,
            reason: "未找到匹配元素".into(),
            candidates: vec![r#"[link] "More information...""#.into()],
        };
        let msg = format_locator_miss(&loc, &out);
        assert!(msg.contains("by=text"));
        assert!(msg.contains("More information..."));
    }
}

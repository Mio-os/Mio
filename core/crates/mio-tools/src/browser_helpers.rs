//! 浏览器观察扫描、触控手势与截图辅助叠加层 JS 构造器（与 `browser_tools.rs` 配合保持模块清晰）。

use crate::platform::{BrowserBackend, BrowserScreenshotCapture};
use crate::registry::arg_str;
use serde_json::{Map, Value};
use std::sync::Arc;

/// 严格校验必需的 0..=1000 归一化整数坐标参数（拒绝省略、null、非整数与越界值，绝不静默默认到中心 500）。
pub(crate) fn require_normalized_coord(args: &Map<String, Value>, key: &str) -> Result<i64, String> {
    let Some(val) = args.get(key) else {
        return Err(format!("缺少必需坐标参数 {key}（0..=1000 的整数）。"));
    };
    if val.is_null() {
        return Err(format!("坐标参数 {key} 不能为 null（需要 0..=1000 的整数）。"));
    }
    let Some(n) = val.as_i64() else {
        return Err(format!("坐标参数 {key} 必须是 0..=1000 范围内的整数（当前值：{val}）。"));
    };
    if !(0..=1000).contains(&n) {
        return Err(format!("坐标参数 {key} 超出合法范围 0..=1000（当前值：{n}）。"));
    }
    Ok(n)
}

/// 严格校验可选正整数参数：省略 / null / 显式 0 视同 `None`（采用默认值）；负数、浮点或非整数一律报错。
pub(crate) fn parse_opt_positive_int(
    args: &Map<String, Value>,
    key: &str,
    max_allowed: Option<usize>,
) -> Result<Option<usize>, String> {
    let Some(val) = args.get(key) else {
        return Ok(None);
    };
    if val.is_null() {
        return Ok(None);
    }
    let Some(n) = val.as_i64() else {
        return Err(format!("参数 {key} 必须是非负整数（当前值：{val}）。"));
    };
    if n < 0 {
        return Err(format!("参数 {key} 不能为负数（当前值：{n}）。"));
    }
    if n == 0 {
        return Ok(None);
    }
    let u = usize::try_from(n)
        .map_err(|_| format!("参数 {key} 数值过大（当前值：{n}）。"))?;
    if let Some(max) = max_allowed {
        if u > max {
            return Err(format!("参数 {key} 超出上限 {max}（当前值：{u}）。"));
        }
    }
    Ok(Some(u))
}

/// 严格校验可选枚举字符串参数：省略 / null / 空串走 `default`；非字符串或不在 `allowed` 列表内一律报错。
pub(crate) fn parse_opt_enum(
    args: &Map<String, Value>,
    key: &str,
    allowed: &[&str],
    default: Option<&str>,
) -> Result<Option<String>, String> {
    let Some(val) = args.get(key) else {
        return Ok(default.map(str::to_string));
    };
    if val.is_null() {
        return Ok(default.map(str::to_string));
    }
    let Some(raw) = val.as_str() else {
        return Err(format!(
            "参数 {key} 必须是字符串（合法值：{}，当前值：{val}）。",
            allowed.join(" / ")
        ));
    };
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Ok(default.map(str::to_string));
    }
    let lower = trimmed.to_ascii_lowercase();
    if allowed.contains(&lower.as_str()) {
        Ok(Some(lower))
    } else {
        Err(format!(
            "不支持的 {key}：{trimmed}（合法值：{}）。",
            allowed.join(" / ")
        ))
    }
}

/// 构造 `browser_observe` 的真实 DOM 交互控件与表格扫描脚本，完整消费
/// `query` / `kind` / `region` / `scope` / `offset` / `text_offset` 全部参数。
pub fn build_observe_js(args: &Map<String, Value>) -> String {
    let query = serde_json::to_string(arg_str(args, "query").unwrap_or("")).unwrap_or_else(|_| "\"\"".into());
    let kind = serde_json::to_string(arg_str(args, "kind").unwrap_or("")).unwrap_or_else(|_| "\"\"".into());
    let region = serde_json::to_string(arg_str(args, "region").unwrap_or("")).unwrap_or_else(|_| "\"\"".into());
    let scope = serde_json::to_string(arg_str(args, "scope").unwrap_or("loaded")).unwrap_or_else(|_| "\"loaded\"".into());
    let offset = args.get("offset").and_then(Value::as_u64).unwrap_or(0);
    let text_offset = args.get("text_offset").and_then(Value::as_u64).unwrap_or(0);

    format!(
        r#"(function(){{
  const query = ({query}).trim().toLowerCase();
  const wantKind = ({kind}).trim().toLowerCase();
  const regionSel = ({region}).trim();
  const scope = ({scope}).trim().toLowerCase();
  const offset = {offset};
  const textOffset = {text_offset};
  const limit = 60;

  let root = document;
  if (regionSel) {{
    try {{
      const found = document.querySelector(regionSel);
      if (!found) {{
        const landmark = Array.from(document.querySelectorAll('main,nav,header,footer,aside,form,section,[role]'))
          .find(e => ((e.getAttribute('aria-label') || e.getAttribute('role') || e.tagName) || '').toLowerCase().includes(regionSel.toLowerCase()));
        if (!landmark) return JSON.stringify({{ ok: false, error: '未找到匹配的 region 区域：' + regionSel }});
        root = landmark;
      }} else {{
        root = found;
      }}
    }} catch (e) {{
      return JSON.stringify({{ ok: false, error: 'region 选择器无效：' + e.message }});
    }}
  }}

  function norm(s) {{ return String(s || '').replace(/\s+/g, ' ').trim(); }}
  function classify(el) {{
    const tag = (el.tagName || '').toLowerCase();
    const role = (el.getAttribute('role') || '').toLowerCase();
    if (tag === 'a' && el.hasAttribute('href')) return 'link';
    if (tag === 'select' || role === 'combobox') return 'select';
    if (tag === 'textarea') return 'input';
    if (tag === 'input') {{
      const t = (el.type || 'text').toLowerCase();
      if (t === 'checkbox') return 'checkbox';
      if (t === 'radio') return 'radio';
      if (t === 'button' || t === 'submit' || t === 'reset') return 'button';
      return 'input';
    }}
    if (role === 'switch') return 'switch';
    if (role === 'checkbox') return 'checkbox';
    if (role === 'radio') return 'radio';
    if (tag === 'button' || role === 'button') return 'button';
    if (role === 'link') return 'link';
    return 'button';
  }}
  function kindMatches(k, want) {{
    if (!want) return true;
    if (want === 'toggle') return k === 'checkbox' || k === 'switch' || k === 'radio';
    return k === want;
  }}
  function inViewport(r) {{
    return r.bottom >= 0 && r.right >= 0 && r.top <= window.innerHeight && r.left <= window.innerWidth;
  }}
  function isVisible(el) {{
    const st = getComputedStyle(el);
    if (st.display === 'none' || st.visibility === 'hidden' || Number(st.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0) return false;
    if (scope === 'viewport' && !inViewport(r)) return false;
    return true;
  }}
  function labelOf(el) {{
    return norm(
      el.getAttribute('aria-label')
      || el.getAttribute('placeholder')
      || el.getAttribute('title')
      || (el.tagName === 'INPUT' && (el.type === 'submit' || el.type === 'button') ? el.value : '')
      || el.innerText
      || el.textContent
      || ''
    ).slice(0, 120);
  }}

  const sel = 'a[href],button,input:not([type="hidden"]),textarea,select,summary,[role="button"],[role="link"],[role="checkbox"],[role="radio"],[role="switch"],[role="combobox"],[role="tab"]';
  const all = Array.from(root.querySelectorAll(sel));
  const controls = [];
  for (const el of all) {{
    if (!isVisible(el)) continue;
    const k = classify(el);
    if (!kindMatches(k, wantKind)) continue;
    const label = labelOf(el);
    const href = el.tagName === 'A' ? (el.getAttribute('href') || '') : '';
    const val = (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT') ? String(el.value || '').slice(0, 60) : '';
    const hay = (k + ' ' + label + ' ' + href + ' ' + val + ' ' + (el.id || '') + ' ' + (el.name || '')).toLowerCase();
    if (query && !hay.includes(query)) continue;
    const r = el.getBoundingClientRect();
    const cx = Math.round((r.left + r.width / 2) * 1000 / Math.max(1, window.innerWidth));
    const cy = Math.round((r.top + r.height / 2) * 1000 / Math.max(1, window.innerHeight));
    const cssHint = el.id
      ? '#' + CSS.escape(el.id)
      : (el.name ? (el.tagName.toLowerCase() + '[name="' + String(el.name).replace(/"/g, '\\"') + '"]')
        : (el.getAttribute('data-testid') ? '[data-testid="' + String(el.getAttribute('data-testid')).replace(/"/g, '\\"') + '"]' : ''));
    controls.push({{
      kind: k,
      label,
      id: el.id || '',
      selector: cssHint,
      href: href.slice(0, 100),
      value: val,
      pos: [cx, cy]
    }});
  }}

  const totalControls = controls.length;
  const pageControls = controls.slice(offset, offset + limit);

  const tables = Array.from(root.querySelectorAll('table')).slice(0, 5).map((tb, idx) => {{
    const rows = Array.from(tb.querySelectorAll('tr')).slice(0, 8).map(tr =>
      Array.from(tr.querySelectorAll('th,td')).slice(0, 8).map(td => norm(td.innerText).slice(0, 60))
    ).filter(r => r.length > 0);
    return {{ index: idx, rows }};
  }}).filter(t => t.rows.length > 0);

  const bodyEl = root === document ? document.body : root;
  const bodyText = norm((bodyEl && bodyEl.innerText) || '');
  const textSlice = bodyText.slice(textOffset, textOffset + 1200);

  return JSON.stringify({{
    ok: true,
    title: document.title || '',
    url: location.href || '',
    totalControls,
    offset,
    controls: pageControls,
    tables,
    textTotal: bodyText.length,
    textOffset,
    textSnippet: textSlice
  }});
}})()"#
    )
}

/// 构造 `browser_touch` 的真实触控/指针手势脚本（支持 `tap` / `double_tap` / `long_press` / 2D `swipe`）。
pub fn build_touch_js(action: &str, args: &Map<String, Value>) -> Result<String, String> {
    let action_norm = action.trim().to_ascii_lowercase();
    match action_norm.as_str() {
        "tap" | "double_tap" => {
            let x = require_normalized_coord(args, "x")?;
            let y = require_normalized_coord(args, "y")?;
            let is_double = action_norm == "double_tap";
            Ok(format!(
                r#"(function(){{
  const px = Math.round(window.innerWidth * {x} / 1000);
  const py = Math.round(window.innerHeight * {y} / 1000);
  const el = document.elementFromPoint(px, py);
  if (!el) return JSON.stringify({{ ok: false, error: '坐标 ({x},{y}) 处无可见元素 (no_element_at_point)' }});
  const init = {{ bubbles: true, cancelable: true, clientX: px, clientY: py, pointerId: 1, pointerType: 'touch' }};
  const fireTap = (detail) => {{
    el.dispatchEvent(new PointerEvent('pointerdown', init));
    el.dispatchEvent(new MouseEvent('mousedown', {{ ...init, detail }}));
    el.dispatchEvent(new PointerEvent('pointerup', init));
    el.dispatchEvent(new MouseEvent('mouseup', {{ ...init, detail }}));
    el.click();
  }};
  fireTap(1);
  if ({is_double}) {{
    fireTap(2);
    el.dispatchEvent(new MouseEvent('dblclick', {{ ...init, detail: 2 }}));
  }}
  return JSON.stringify({{ ok: true, message: ({is_double} ? 'double_tapped:' : 'tapped:') + el.tagName + ' @(' + px + ',' + py + ')' }});
}})()"#
            ))
        }
        "long_press" => {
            let x = require_normalized_coord(args, "x")?;
            let y = require_normalized_coord(args, "y")?;
            let dur = parse_opt_positive_int(args, "duration_ms", None)?
                .map(|v| v as u64)
                .unwrap_or(600)
                .clamp(200, 5_000);
            Ok(format!(
                r#"(async function(){{
  const px = Math.round(window.innerWidth * {x} / 1000);
  const py = Math.round(window.innerHeight * {y} / 1000);
  const el = document.elementFromPoint(px, py);
  if (!el) return JSON.stringify({{ ok: false, error: '坐标 ({x},{y}) 处无可见元素 (no_element_at_point)' }});
  const init = {{ bubbles: true, cancelable: true, clientX: px, clientY: py, pointerId: 1, pointerType: 'touch' }};
  el.dispatchEvent(new PointerEvent('pointerdown', init));
  el.dispatchEvent(new MouseEvent('mousedown', init));
  await new Promise(r => setTimeout(r, {dur}));
  el.dispatchEvent(new MouseEvent('contextmenu', init));
  el.dispatchEvent(new PointerEvent('pointerup', init));
  el.dispatchEvent(new MouseEvent('mouseup', init));
  return JSON.stringify({{ ok: true, message: 'long_pressed:' + el.tagName + ' ' + {dur} + 'ms @(' + px + ',' + py + ')' }});
}})()"#
            ))
        }
        "swipe" => {
            let fx = require_normalized_coord(args, "from_x")?;
            let fy = require_normalized_coord(args, "from_y")?;
            let tx = require_normalized_coord(args, "to_x")?;
            let ty = require_normalized_coord(args, "to_y")?;
            let dur = parse_opt_positive_int(args, "duration_ms", None)?
                .map(|v| v as u64)
                .unwrap_or(260)
                .clamp(50, 3_000);
            Ok(format!(
                r#"(async function(){{
  const sx = Math.round(window.innerWidth * {fx} / 1000);
  const sy = Math.round(window.innerHeight * {fy} / 1000);
  const ex = Math.round(window.innerWidth * {tx} / 1000);
  const ey = Math.round(window.innerHeight * {ty} / 1000);
  const target = document.elementFromPoint(sx, sy) || document.body;
  const steps = 6;
  const base = {{ bubbles: true, cancelable: true, pointerId: 1, pointerType: 'touch' }};
  target.dispatchEvent(new PointerEvent('pointerdown', {{ ...base, clientX: sx, clientY: sy }}));
  target.dispatchEvent(new MouseEvent('mousedown', {{ ...base, clientX: sx, clientY: sy }}));
  for (let i = 1; i <= steps; i++) {{
    const cx = Math.round(sx + (ex - sx) * i / steps);
    const cy = Math.round(sy + (ey - sy) * i / steps);
    await new Promise(r => setTimeout(r, Math.max(8, Math.round({dur} / steps))));
    target.dispatchEvent(new PointerEvent('pointermove', {{ ...base, clientX: cx, clientY: cy }}));
    target.dispatchEvent(new MouseEvent('mousemove', {{ ...base, clientX: cx, clientY: cy }}));
  }}
  target.dispatchEvent(new PointerEvent('pointerup', {{ ...base, clientX: ex, clientY: ey }}));
  target.dispatchEvent(new MouseEvent('mouseup', {{ ...base, clientX: ex, clientY: ey }}));
  const dx = sx - ex;
  const dy = sy - ey;
  window.scrollBy(dx, dy);
  return JSON.stringify({{ ok: true, message: 'swiped (' + sx + ',' + sy + ')->(' + ex + ',' + ey + ') scroll=(' + Math.round(window.scrollX) + ',' + Math.round(window.scrollY) + ')' }});
}})()"#
            ))
        }
        other => Err(format!(
            "不支持的 browser_touch action：{other}（仅支持 tap / double_tap / long_press / swipe）"
        )),
    }
}

/// 在截屏前注入可选的 0..1000 网格线与可交互元素编号标记层（截屏后立即移除，不污染页面）。
pub fn build_screenshot_overlay_js(grid: bool, numbers: bool) -> String {
    format!(
        r#"(function(){{
  const prev = document.getElementById('__mio_shot_overlay__');
  if (prev) prev.remove();
  const root = document.createElement('div');
  root.id = '__mio_shot_overlay__';
  root.style.cssText = 'position:fixed;top:0;right:0;bottom:0;left:0;pointer-events:none;z-index:2147483647;';
  if ({grid}) {{
    for (let p = 100; p < 1000; p += 100) {{
      const h = document.createElement('div');
      h.style.cssText = 'position:fixed;left:0;right:0;top:' + (p/10) + '%;border-top:1px dashed rgba(255,64,64,0.45);font:10px monospace;color:#d00;';
      h.textContent = String(p);
      root.appendChild(h);
      const v = document.createElement('div');
      v.style.cssText = 'position:fixed;top:0;bottom:0;left:' + (p/10) + '%;border-left:1px dashed rgba(255,64,64,0.45);font:10px monospace;color:#d00;';
      v.textContent = String(p);
      root.appendChild(v);
    }}
  }}
  if ({numbers}) {{
    const els = Array.from(document.querySelectorAll('a[href],button,input:not([type="hidden"]),textarea,select,[role="button"]'));
    let n = 1;
    for (const el of els) {{
      if (n > 80) break;
      const r = el.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0 || r.bottom < 0 || r.top > window.innerHeight) continue;
      const badge = document.createElement('div');
      badge.style.cssText = 'position:fixed;left:' + Math.max(0, r.left) + 'px;top:' + Math.max(0, r.top) + 'px;background:#e11d48;color:#fff;font:bold 11px monospace;padding:0 3px;border-radius:3px;';
      badge.textContent = String(n++);
      root.appendChild(badge);
    }}
  }}
  document.documentElement.appendChild(root);
  return 'ok';
}})()"#
    )
}

pub const SCREENSHOT_OVERLAY_REMOVE_JS: &str =
    "(function(){ const el = document.getElementById('__mio_shot_overlay__'); if (el) el.remove(); return 'ok'; })()";

/// 截图叠层 RAII 清理守卫：即使截图 Future 被外部强行 Drop，也能尽力移除 `#__mio_shot_overlay__` 避免污染页面。
struct ScreenshotOverlayGuard {
    backend: Arc<dyn BrowserBackend>,
    tab_id: Option<String>,
    armed: bool,
}

impl ScreenshotOverlayGuard {
    fn new(backend: Arc<dyn BrowserBackend>, tab_id: Option<&str>) -> Self {
        Self {
            backend,
            tab_id: tab_id.map(str::to_string),
            armed: true,
        }
    }

    fn disarm(&mut self) {
        self.armed = false;
    }
}

impl Drop for ScreenshotOverlayGuard {
    fn drop(&mut self) {
        if self.armed {
            self.armed = false;
            if let Ok(handle) = tokio::runtime::Handle::try_current() {
                let backend = Arc::clone(&self.backend);
                let tab_id = self.tab_id.clone();
                handle.spawn(async move {
                    let _ = tokio::time::timeout(
                        std::time::Duration::from_secs(2),
                        backend.eval_js(tab_id.as_deref(), SCREENSHOT_OVERLAY_REMOVE_JS),
                    )
                    .await;
                });
            }
        }
    }
}

pub(crate) async fn capture_with_overlay_cleanup(
    backend: &Arc<dyn BrowserBackend>,
    tab: Option<&str>,
    grid: bool,
    numbers: bool,
    quality: Option<u8>,
    cancel: &tokio_util::sync::CancellationToken,
) -> Result<BrowserScreenshotCapture, String> {
    let mut overlay_guard = None;
    let mut cancelled_during_inject = false;
    if grid || numbers {
        // 先武装 RAII 清理守卫再等待注入叠层（移除不存在的叠层节点天然幂等），防止注入阶段被取消或外部 Drop 遗留叠层。
        overlay_guard = Some(ScreenshotOverlayGuard::new(Arc::clone(backend), tab));
        let overlay_js = build_screenshot_overlay_js(grid, numbers);
        tokio::select! {
            biased;
            _ = cancel.cancelled() => {
                cancelled_during_inject = true;
            }
            inject_res = backend.eval_js(tab, &overlay_js) => {
                if let Err(err) = inject_res {
                    tracing::warn!(error = %err, "browser_screenshot 注入叠层脚本失败，将继续执行裸截图");
                }
            }
        }
    }
    let res = if cancelled_during_inject {
        Err("已取消 browser_screenshot 截屏。".to_string())
    } else {
        tokio::select! {
            biased;
            _ = cancel.cancelled() => Err("已取消 browser_screenshot 截屏。".to_string()),
            r = backend.screenshot_captured_to_file(tab, false, false, quality) => r,
        }
    };
    if let Some(mut guard) = overlay_guard {
        let _ = tokio::time::timeout(
            std::time::Duration::from_secs(2),
            backend.eval_js(tab, SCREENSHOT_OVERLAY_REMOVE_JS),
        )
        .await;
        guard.disarm();
    }
    res
}

fn ephemeral_screenshot_dir() -> std::path::PathBuf {
    let base = if let Some(td) = std::env::var("TMPDIR").ok().filter(|s| !s.trim().is_empty()) {
        std::path::PathBuf::from(td)
    } else {
        std::env::temp_dir() // temp-dir-ok: Read 工具临时截图缓存落系统临时目录，绝不污染用户 workspace_root（Android 优先通过 cached_path 落 cacheDir）
    };
    base.join("mio-browser-shots")
}

fn write_ephemeral_browser_screenshot_in_dir(
    dir: &std::path::Path,
    bytes: &[u8],
    ext: &str,
) -> std::io::Result<std::path::PathBuf> {
    const MAX_KEEP: usize = 20;
    std::fs::create_dir_all(dir)?;
    if let Ok(entries) = std::fs::read_dir(dir) {
        let mut files: Vec<(std::path::PathBuf, std::time::SystemTime)> = entries
            .flatten()
            .filter_map(|e| {
                let p = e.path();
                let m = e.metadata().ok()?;
                if !m.is_file() {
                    return None;
                }
                Some((p, m.modified().unwrap_or(std::time::SystemTime::UNIX_EPOCH)))
            })
            .collect();
        if files.len() >= MAX_KEEP {
            files.sort_by_key(|a| std::cmp::Reverse(a.1));
            for (old, _) in files.into_iter().skip(MAX_KEEP - 1) {
                let _ = std::fs::remove_file(old);
            }
        }
    }
    let ts = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    let nonce = &uuid::Uuid::new_v4().simple().to_string()[..8];
    let dest = dir.join(format!("browser_{ts}_{nonce}.{ext}"));
    std::fs::write(&dest, bytes)?;
    Ok(dest)
}

pub(crate) async fn write_ephemeral_browser_screenshot(
    bytes: Vec<u8>,
    ext: &'static str,
) -> std::io::Result<std::path::PathBuf> {
    tokio::task::spawn_blocking(move || {
        let dir = ephemeral_screenshot_dir();
        write_ephemeral_browser_screenshot_in_dir(&dir, &bytes, ext)
    })
    .await
    .map_err(std::io::Error::other)?
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn ephemeral_screenshot_offloads_write_and_enforces_retention_cap() {
        let dir = std::env::temp_dir().join(format!("mio-shot-helper-{}", uuid::Uuid::new_v4()));
        let mut last = None;
        for idx in 0..23u8 {
            let dir_c = dir.clone();
            let payload = vec![idx; 16];
            let path = tokio::task::spawn_blocking(move || {
                write_ephemeral_browser_screenshot_in_dir(&dir_c, &payload, "png")
            })
            .await
            .unwrap()
            .unwrap();
            last = Some(path);
        }
        let newest = last.unwrap();
        assert_eq!(tokio::fs::read(&newest).await.unwrap(), vec![22u8; 16]);
        let count = std::fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .filter(|e| e.metadata().map(|m| m.is_file()).unwrap_or(false))
            .count();
        assert!(count <= 20, "ephemeral screenshot dir must prune to <= 20 files, got {count}");
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn build_touch_js_accepts_uppercase_actions() {
        let args = serde_json::json!({ "x": 500, "y": 500 });
        let map = args.as_object().unwrap();
        assert!(build_touch_js("TAP", map).is_ok());
        assert!(build_touch_js("Double_Tap", map).is_ok());
        assert!(build_touch_js("UNKNOWN", map).is_err());
    }
}

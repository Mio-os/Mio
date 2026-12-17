//! 浏览器观察扫描、触控手势与截图辅助叠加层 JS 构造器（与 `browser_tools.rs` 配合保持模块清晰）。

use crate::registry::arg_str;
use serde_json::{Map, Value};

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
    match action {
        "tap" | "double_tap" => {
            let x = args.get("x").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let y = args.get("y").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let is_double = action == "double_tap";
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
            let x = args.get("x").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let y = args.get("y").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let dur = crate::registry::opt_positive_u64(args, "duration_ms")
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
            let fx = args.get("from_x").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let fy = args.get("from_y").and_then(Value::as_i64).unwrap_or(700).clamp(0, 1000);
            let tx = args.get("to_x").and_then(Value::as_i64).unwrap_or(500).clamp(0, 1000);
            let ty = args.get("to_y").and_then(Value::as_i64).unwrap_or(200).clamp(0, 1000);
            let dur = crate::registry::opt_positive_u64(args, "duration_ms")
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

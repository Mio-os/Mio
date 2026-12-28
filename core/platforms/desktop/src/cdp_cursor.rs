//! 浏览器可视化虚拟光标与真实 CDP 鼠标事件辅助模块：
//! - 仅在可见窗口（`reveal=true`）下注入 Shadow DOM 隔离的 `pointer-events:none` 虚拟光标与点击波纹；
//! - 绝不抢占用户物理鼠标键盘，所有移动与点击均通过 CDP `Input.dispatchMouseEvent` 投递到浏览器内部。

use serde_json::Value;

/// Shadow DOM 隔离的无侵入虚拟光标与点击涟漪叠加层（幂等注入）。
pub const VISUAL_CURSOR_INSTALL_JS: &str = r#"(function(){
  if (window.__mioCdpCursorInstalled) return 'OK';
  window.__mioCdpCursorInstalled = true;
  const host = document.createElement('div');
  host.id = '__mio_cdp_cursor_host';
  host.style.cssText = 'position:fixed;inset:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483647;overflow:hidden;';
  (document.documentElement || document.body).appendChild(host);
  const shadow = host.attachShadow({ mode: 'open' });
  shadow.innerHTML = `
    <style>
      .cursor {
        position: fixed;
        left: -40px; top: -40px;
        width: 18px; height: 18px;
        border-radius: 50%;
        background: rgba(56, 139, 253, 0.85);
        border: 2px solid #ffffff;
        box-shadow: 0 2px 10px rgba(37, 99, 235, 0.55);
        transform: translate(-50%, -50%) scale(1);
        transition: left 55ms linear, top 55ms linear, transform 90ms ease-out, background 120ms;
        pointer-events: none;
      }
      .cursor.down {
        transform: translate(-50%, -50%) scale(0.75);
        background: rgba(16, 185, 129, 0.95);
      }
      .badge {
        position: fixed;
        left: -40px; top: -40px;
        margin: 12px 0 0 12px;
        padding: 2px 6px;
        border-radius: 6px;
        font: 600 10px/1.2 system-ui, -apple-system, sans-serif;
        color: #fff;
        background: rgba(15, 23, 42, 0.82);
        transition: left 55ms linear, top 55ms linear;
        pointer-events: none;
      }
      .ripple {
        position: fixed;
        border-radius: 50%;
        border: 2px solid rgba(56, 139, 253, 0.9);
        transform: translate(-50%, -50%);
        pointer-events: none;
        animation: mio-ripple 420ms ease-out forwards;
      }
      @keyframes mio-ripple {
        0% { width: 4px; height: 4px; opacity: 0.95; }
        100% { width: 46px; height: 46px; opacity: 0; background: rgba(56, 139, 253, 0.18); }
      }
    </style>
    <div id="c" class="cursor"></div>
    <div id="b" class="badge">Mio</div>
    <div id="r"></div>
  `;
  const c = shadow.getElementById('c');
  const b = shadow.getElementById('b');
  const r = shadow.getElementById('r');
  window.addEventListener('mousemove', (e) => {
    const x = e.clientX + 'px', y = e.clientY + 'px';
    c.style.left = x; c.style.top = y;
    b.style.left = x; b.style.top = y;
  }, { capture: true, passive: true });
  window.addEventListener('mousedown', (e) => {
    c.classList.add('down');
    const rip = document.createElement('div');
    rip.className = 'ripple';
    rip.style.left = e.clientX + 'px';
    rip.style.top = e.clientY + 'px';
    r.appendChild(rip);
    setTimeout(() => rip.remove(), 440);
  }, { capture: true, passive: true });
  window.addEventListener('mouseup', () => {
    c.classList.remove('down');
  }, { capture: true, passive: true });
  return 'INSTALLED';
})()"#;

#[derive(Debug)]
pub struct ElementLocateResult {
    pub found: bool,
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
    pub tag: String,
}

impl ElementLocateResult {
    pub fn parse_json(raw: &str) -> Option<Self> {
        let v: Value = serde_json::from_str(raw).ok()?;
        Some(Self {
            found: v.get("found").and_then(Value::as_bool).unwrap_or(false),
            x: v.get("x").and_then(Value::as_f64).unwrap_or(0.0),
            y: v.get("y").and_then(Value::as_f64).unwrap_or(0.0),
            width: v.get("width").and_then(Value::as_f64).unwrap_or(0.0),
            height: v.get("height").and_then(Value::as_f64).unwrap_or(0.0),
            tag: v.get("tag").and_then(Value::as_str).unwrap_or("").to_string(),
        })
    }
}

/// 定位元素并将其滚动至视口中央，返回精确客户端中心坐标。
pub fn locator_center_js(selector: &str) -> String {
    let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
    format!(
        r#"(function(){{
          const el = document.querySelector({sel_json});
          if (!el) return JSON.stringify({{ found: false }});
          if (typeof el.scrollIntoView === 'function') {{
            el.scrollIntoView({{ block: 'center', inline: 'center', behavior: 'instant' }});
          }}
          const rect = el.getBoundingClientRect();
          return JSON.stringify({{
            found: true,
            x: rect.left + rect.width / 2,
            y: rect.top + rect.height / 2,
            width: rect.width,
            height: rect.height,
            tag: el.tagName || ''
          }});
        }})()"#
    )
}

/// 页面正文快照提取脚本。
pub const PAGE_SNAPSHOT_JS: &str = r#"(function(){
  const title = document.title || '';
  const url = location.href || '';
  const text = (document.body ? document.body.innerText : '').slice(0, 16000);
  return '# ' + title + '\nURL: ' + url + '\n\n' + text;
})()"#;

/// 当元素无几何矩形时使用的 DOM 回退点击脚本。
pub fn fallback_dom_click_js(selector: &str) -> String {
    let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
    format!(
        "(function(){{const el=document.querySelector({sel_json});if(!el)return 'NOT_FOUND';el.click();return 'CLICKED:'+(el.tagName||'');}})()"
    )
}

/// 兼容 React / Vue 受控输入框的原生原型链值写入脚本。
pub fn react_safe_type_js(selector: &str, text: &str) -> String {
    let sel_json = serde_json::to_string(selector).unwrap_or_else(|_| "\"\"".into());
    let txt_json = serde_json::to_string(text).unwrap_or_else(|_| "\"\"".into());
    format!(
        r#"(function(){{
          const el = document.querySelector({sel_json});
          if (!el) return 'NOT_FOUND';
          el.focus();
          const proto = el.tagName === 'TEXTAREA'
            ? window.HTMLTextAreaElement && window.HTMLTextAreaElement.prototype
            : window.HTMLInputElement && window.HTMLInputElement.prototype;
          const setter = proto && Object.getOwnPropertyDescriptor(proto, 'value')?.set;
          if (setter) setter.call(el, {txt_json});
          else el.value = {txt_json};
          el.dispatchEvent(new Event('input', {{ bubbles: true }}));
          el.dispatchEvent(new Event('change', {{ bubbles: true }}));
          return 'TYPED';
        }})()"#
    )
}

/// 生成从起点平滑插值到目标点的鼠标轨迹点（供可见窗口下渲染平滑光标轨迹）。
pub fn interpolate_path(from: (f64, f64), to: (f64, f64), steps: usize) -> Vec<(f64, f64)> {
    let n = steps.max(1);
    (1..=n)
        .map(|i| {
            let t = (i as f64) / (n as f64);
            let ease = 1.0 - (1.0 - t).powi(2);
            (
                from.0 + (to.0 - from.0) * ease,
                from.1 + (to.1 - from.1) * ease,
            )
        })
        .collect()
}

/// 生成单个 CDP `Input.dispatchMouseEvent` 参数对象。
pub fn mouse_event_params(kind: &str, x: f64, y: f64, with_left_click: bool) -> serde_json::Value {
    if with_left_click {
        serde_json::json!({ "type": kind, "x": x, "y": y, "button": "left", "clickCount": 1 })
    } else {
        serde_json::json!({ "type": kind, "x": x, "y": y })
    }
}

/// 为指定目标中心生成完整的非抢占点击事件序列（可见窗口带 4 步平滑轨迹）。
pub fn build_click_sequence(x: f64, y: f64, visible: bool) -> Vec<(serde_json::Value, u64)> {
    let mut seq = Vec::new();
    if visible {
        let from = ((x - 140.0).max(8.0), (y - 90.0).max(8.0));
        for (mx, my) in interpolate_path(from, (x, y), 4) {
            seq.push((mouse_event_params("mouseMoved", mx, my, false), 26));
        }
    } else {
        seq.push((mouse_event_params("mouseMoved", x, y, false), 0));
    }
    seq.push((mouse_event_params("mousePressed", x, y, true), 0));
    seq.push((mouse_event_params("mouseReleased", x, y, true), 0));
    seq
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn interpolate_path_reaches_exact_target() {
        let pts = interpolate_path((10.0, 20.0), (210.0, 120.0), 4);
        assert_eq!(pts.len(), 4);
        let last = pts.last().unwrap();
        assert!((last.0 - 210.0).abs() < 1e-6);
        assert!((last.1 - 120.0).abs() < 1e-6);
    }
}

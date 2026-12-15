//! QuickJS 插件沙箱的轻量标准 Web API Polyfill（零原生扩展依赖，五端行为一致）：
//! 补齐 `atob` / `btoa` / `TextEncoder` / `TextDecoder` / `URL` / `URLSearchParams`，
//! 与浏览器和 Node.js 插件生态对齐。

pub const WEB_API_POLYFILLS: &str = r#"
(() => {
  const B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  const B64_MAP = Object.create(null);
  for (let i = 0; i < B64.length; i++) B64_MAP[B64[i]] = i;

  if (typeof globalThis.btoa !== "function") {
    globalThis.btoa = (input) => {
      const str = String(input);
      let out = "";
      for (let i = 0; i < str.length; i += 3) {
        const a = str.charCodeAt(i);
        const b = i + 1 < str.length ? str.charCodeAt(i + 1) : NaN;
        const c = i + 2 < str.length ? str.charCodeAt(i + 2) : NaN;
        if (a > 255 || b > 255 || c > 255) throw new Error("InvalidCharacterError: btoa expects Latin1 string");
        const n = (a << 16) | ((isNaN(b) ? 0 : b) << 8) | (isNaN(c) ? 0 : c);
        out += B64[(n >> 18) & 63] + B64[(n >> 12) & 63] + (isNaN(b) ? "=" : B64[(n >> 6) & 63]) + (isNaN(c) ? "=" : B64[n & 63]);
      }
      return out;
    };
  }

  if (typeof globalThis.atob !== "function") {
    globalThis.atob = (input) => {
      const str = String(input).replace(/[\t\n\f\r ]+/g, "");
      if (str.length % 4 === 1) throw new Error("InvalidCharacterError: invalid base64 length");
      let out = "";
      for (let i = 0; i < str.length; i += 4) {
        const c0 = B64_MAP[str[i]];
        const c1 = B64_MAP[str[i + 1]];
        const p2 = str[i + 2];
        const p3 = str[i + 3];
        const c2 = p2 === "=" || p2 === undefined ? 0 : B64_MAP[p2];
        const c3 = p3 === "=" || p3 === undefined ? 0 : B64_MAP[p3];
        if (c0 === undefined || c1 === undefined || c2 === undefined || c3 === undefined) {
          throw new Error("InvalidCharacterError: invalid base64 char");
        }
        const n = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
        out += String.fromCharCode((n >> 16) & 255);
        if (p2 !== "=" && p2 !== undefined) out += String.fromCharCode((n >> 8) & 255);
        if (p3 !== "=" && p3 !== undefined) out += String.fromCharCode(n & 255);
      }
      return out;
    };
  }

  if (typeof globalThis.TextEncoder !== "function") {
    globalThis.TextEncoder = class TextEncoder {
      constructor() { this.encoding = "utf-8"; }
      encode(input = "") {
        const s = String(input);
        const bytes = [];
        for (let i = 0; i < s.length; i++) {
          let cp = s.charCodeAt(i);
          if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < s.length) {
            const lo = s.charCodeAt(i + 1);
            if (lo >= 0xdc00 && lo <= 0xdfff) {
              cp = 0x10000 + ((cp - 0xd800) << 10) + (lo - 0xdc00);
              i++;
            }
          }
          if (cp <= 0x7f) {
            bytes.push(cp);
          } else if (cp <= 0x7ff) {
            bytes.push(0xc0 | (cp >> 6), 0x80 | (cp & 0x3f));
          } else if (cp <= 0xffff) {
            bytes.push(0xe0 | (cp >> 12), 0x80 | ((cp >> 6) & 0x3f), 0x80 | (cp & 0x3f));
          } else {
            bytes.push(
              0xf0 | (cp >> 18),
              0x80 | ((cp >> 12) & 0x3f),
              0x80 | ((cp >> 6) & 0x3f),
              0x80 | (cp & 0x3f),
            );
          }
        }
        return new Uint8Array(bytes);
      }
    };
  }

  if (typeof globalThis.TextDecoder !== "function") {
    globalThis.TextDecoder = class TextDecoder {
      constructor(label = "utf-8") { this.encoding = String(label || "utf-8").toLowerCase(); }
      decode(input) {
        if (!input) return "";
        const bytes = input instanceof Uint8Array
          ? input
          : ArrayBuffer.isView(input)
            ? new Uint8Array(input.buffer, input.byteOffset, input.byteLength)
            : new Uint8Array(input);
        let out = "";
        for (let i = 0; i < bytes.length;) {
          const b0 = bytes[i++];
          if (b0 < 0x80) {
            out += String.fromCharCode(b0);
          } else if ((b0 & 0xe0) === 0xc0 && i < bytes.length) {
            const b1 = bytes[i++];
            out += String.fromCharCode(((b0 & 0x1f) << 6) | (b1 & 0x3f));
          } else if ((b0 & 0xf0) === 0xe0 && i + 1 < bytes.length) {
            const b1 = bytes[i++];
            const b2 = bytes[i++];
            out += String.fromCharCode(((b0 & 0x0f) << 12) | ((b1 & 0x3f) << 6) | (b2 & 0x3f));
          } else if ((b0 & 0xf8) === 0xf0 && i + 2 < bytes.length) {
            const b1 = bytes[i++];
            const b2 = bytes[i++];
            const b3 = bytes[i++];
            let cp = ((b0 & 0x07) << 18) | ((b1 & 0x3f) << 12) | ((b2 & 0x3f) << 6) | (b3 & 0x3f);
            cp -= 0x10000;
            out += String.fromCharCode(0xd800 | (cp >> 10), 0xdc00 | (cp & 0x3ff));
          } else {
            out += "\uFFFD";
          }
        }
        return out;
      }
    };
  }

  if (typeof globalThis.URLSearchParams !== "function") {
    const enc = (v) => encodeURIComponent(String(v)).replace(/%20/g, "+");
    const dec = (v) => decodeURIComponent(String(v).replace(/\+/g, " "));
    globalThis.URLSearchParams = class URLSearchParams {
      constructor(init = "") {
        this._list = [];
        if (typeof init === "string") {
          const s = init.startsWith("?") ? init.slice(1) : init;
          if (s) {
            for (const part of s.split("&")) {
              if (!part) continue;
              const eq = part.indexOf("=");
              const k = eq < 0 ? dec(part) : dec(part.slice(0, eq));
              const v = eq < 0 ? "" : dec(part.slice(eq + 1));
              this._list.push([k, v]);
            }
          }
        } else if (Array.isArray(init)) {
          for (const pair of init) this._list.push([String(pair[0]), String(pair[1] ?? "")]);
        } else if (init && typeof init === "object") {
          if (init instanceof URLSearchParams) {
            for (const [k, v] of init._list) this._list.push([k, v]);
          } else {
            for (const k of Object.keys(init)) this._list.push([k, String(init[k])]);
          }
        }
      }
      append(k, v) { this._list.push([String(k), String(v)]); }
      set(k, v) {
        const ks = String(k), vs = String(v);
        let placed = false;
        this._list = this._list.filter(([ek]) => {
          if (ek !== ks) return true;
          if (!placed) { placed = true; return true; }
          return false;
        }).map(([ek, ev]) => (ek === ks ? [ks, vs] : [ek, ev]));
        if (!placed) this._list.push([ks, vs]);
      }
      get(k) { const ks = String(k); const found = this._list.find(([ek]) => ek === ks); return found ? found[1] : null; }
      getAll(k) { const ks = String(k); return this._list.filter(([ek]) => ek === ks).map(([, ev]) => ev); }
      has(k) { const ks = String(k); return this._list.some(([ek]) => ek === ks); }
      delete(k) { const ks = String(k); this._list = this._list.filter(([ek]) => ek !== ks); }
      entries() { return this._list[Symbol.iterator](); }
      keys() { return this._list.map(([k]) => k)[Symbol.iterator](); }
      values() { return this._list.map(([, v]) => v)[Symbol.iterator](); }
      forEach(fn, thisArg) { for (const [k, v] of this._list) fn.call(thisArg, v, k, this); }
      [Symbol.iterator]() { return this.entries(); }
      toString() { return this._list.map(([k, v]) => enc(k) + "=" + enc(v)).join("&"); }
    };
  }

  if (typeof globalThis.URL !== "function") {
    globalThis.URL = class URL {
      constructor(input, base) {
        let raw = String(input);
        if (base !== undefined) {
          const b = base instanceof URL ? base : new URL(base);
          if (!/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(raw)) {
            if (raw.startsWith("//")) raw = b.protocol + raw;
            else if (raw.startsWith("/")) raw = b.origin + raw;
            else {
              const dir = b.pathname.replace(/[^/]*$/, "");
              raw = b.origin + dir + raw;
            }
          }
        }
        const m = /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/(?:([^:@/?#]*)(?::([^@/?#]*))?@)?(\[[^\]]+\]|[^:/?#]+)(?::(\d+))?([^?#]*)(\?[^#]*)?(#.*)?$/.exec(raw);
        if (!m) throw new TypeError("Invalid URL: " + raw);
        this.protocol = m[1].toLowerCase();
        this.username = m[2] || "";
        this.password = m[3] || "";
        this.hostname = m[4].toLowerCase();
        this.port = m[5] || "";
        this.host = this.port ? this.hostname + ":" + this.port : this.hostname;
        this.origin = this.protocol + "//" + this.host;
        this.pathname = m[6] || "/";
        this.searchParams = new URLSearchParams(m[7] || "");
        this.hash = m[8] || "";
      }
      get search() {
        const s = this.searchParams.toString();
        return s ? "?" + s : "";
      }
      set search(v) { this.searchParams = new URLSearchParams(String(v ?? "")); }
      get href() {
        const auth = this.username ? (this.password ? `${this.username}:${this.password}@` : `${this.username}@`) : "";
        return `${this.protocol}//${auth}${this.host}${this.pathname}${this.search}${this.hash}`;
      }
      toString() { return this.href; }
      toJSON() { return this.href; }
    };
  }
})();
"#;

#[cfg(test)]
mod tests {
    use crate::quickjs_engine::{PluginInvokeOptions, QuickJsPluginRuntime};
    use serde_json::{json, Map};

    #[tokio::test]
    async fn quickjs_web_api_polyfills_roundtrip_base64_utf8_and_url() {
        let dir = std::env::temp_dir().join(format!("mio-qjs-poly-{}", uuid::Uuid::new_v4()));
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(
            dir.join("main.js"),
            r#"
            async function check() {
              const b64 = btoa("hello mio");
              const back = atob(b64);
              const enc = new TextEncoder().encode("你好🚀");
              const dec = new TextDecoder().decode(enc);
              const u = new URL("/v1/search?q=rust+lang&page=2#top", "https://example.com:8443/base/");
              u.searchParams.set("page", "3");
              u.searchParams.append("tag", "mio");
              return JSON.stringify({
                b64,
                back,
                utf8Len: enc.length,
                dec,
                origin: u.origin,
                pathname: u.pathname,
                q: u.searchParams.get("q"),
                href: u.href,
              });
            }
            "#,
        )
        .unwrap();

        let rt = QuickJsPluginRuntime::standalone(dir.join(".data"));
        let opts = PluginInvokeOptions::basic("poly-test", vec![]);
        let out = rt
            .invoke_handler_with_options(&dir, "main.js", "check", &Map::new(), &json!({}), &opts)
            .await
            .unwrap();
        let v: serde_json::Value = serde_json::from_str(&out).unwrap();
        assert_eq!(v["b64"], "aGVsbG8gbWlv");
        assert_eq!(v["back"], "hello mio");
        assert_eq!(v["utf8Len"], 10);
        assert_eq!(v["dec"], "你好🚀");
        assert_eq!(v["origin"], "https://example.com:8443");
        assert_eq!(v["pathname"], "/v1/search");
        assert_eq!(v["q"], "rust lang");
        assert!(v["href"].as_str().unwrap().contains("page=3&tag=mio#top"));
        let _ = std::fs::remove_dir_all(&dir);
    }
}


import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import { extractPluginUi } from "@/api/pluginAdapter";
import type { InstalledPlugin } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import {
  AppIcons,
  isSafeStyleKitCssValue,
  isSyntacticallySafeStyleKitId,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { useThemeStore } from "@/store/themeStore";

interface PluginUiPanelProps {
  plugin: InstalledPlugin;
}

const THEME_VARS = [
  "--mio-bg",
  "--mio-surface",
  "--mio-surface-low",
  "--mio-surface-container",
  "--mio-surface-elevated",
  "--mio-border",
  "--mio-hairline",
  "--mio-text",
  "--mio-text-muted",
  "--mio-accent",
  "--mio-accent-fg",
  "--mio-accent-soft",
  "--mio-accent-soft-fg",
  "--mio-danger",
  "--mio-danger-fg",
  "--mio-danger-soft",
  "--mio-success",
  "--mio-font-ui",
  "--mio-font-mono",
  "--mio-chat-font-family",
  "--mio-radius-xs",
  "--mio-radius-sm",
  "--mio-radius-md",
  "--mio-radius-lg",
  "--mio-border-hairline",
  "--mio-space-sm",
  "--mio-space-base",
];

const PLUGIN_UI_BRIDGE_SHIM = `<script id="mio-plugin-bridge">(function(){
if(window.mioApp)return;
var pending={},seq=0;
window.addEventListener("message",function(ev){
  var d=ev.data;
  if(typeof d==="string"){try{d=JSON.parse(d);}catch(_){return;}}
  if(!d||typeof d!=="object")return;
  if(d.kind==="bridge-reply"&&d.reqId&&pending[d.reqId]){
    var p=pending[d.reqId];delete pending[d.reqId];
    if(d.ok)p.resolve(d.result);else p.reject(new Error(d.error||d.code||"bridge error"));
  }else if(d.id!=null&&pending[String(d.id)]){
    var p2=pending[String(d.id)];delete pending[String(d.id)];
    if(d.ok)p2.resolve(d.result);else p2.reject(new Error(d.error||"plugin action error"));
  }
});
window.mioApp={
  invoke:function(fn,args){
    return new Promise(function(resolve,reject){
      var id="p_"+(++seq);
      pending[id]={resolve:resolve,reject:reject};
      window.parent.postMessage({kind:"bridge-call",reqId:id,cmd:"invoke",args:{fn:String(fn||""),args:args||{}}},"*");
    });
  }
};
})();</script>`;

function isRelativeAssetPath(raw: string): boolean {
  const s = raw.trim();
  if (!s || s.startsWith("#") || s.startsWith("//")) return false;
  return !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(s);
}

function resolveRelativePath(entryPath: string, ref: string): string {
  const cleanRef = ref.split("?")[0].split("#")[0].trim();
  const baseParts = entryPath.replace(/\\/g, "/").split("/");
  baseParts.pop();
  const merged = cleanRef.startsWith("/")
    ? cleanRef.replace(/^\/+/, "").split("/")
    : [...baseParts, ...cleanRef.split("/")];
  const out: string[] = [];
  for (const part of merged) {
    if (!part || part === ".") continue;
    if (part === "..") {
      out.pop();
    } else {
      out.push(part);
    }
  }
  return out.join("/");
}

function blobToDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(reader.error || new Error("read blob failed"));
    reader.readAsDataURL(blob);
  });
}

function buildThemeStyleTag(resolvedMode: "light" | "dark"): string {
  if (typeof window === "undefined" || typeof document === "undefined") return "";
  const computed = getComputedStyle(document.documentElement);
  const rules = THEME_VARS.map((v) => {
    const val = computed.getPropertyValue(v).trim();
    return val && isSafeStyleKitCssValue(val) ? `${v}:${val};` : "";
  })
    .filter(Boolean)
    .join("");
  const scheme =
    document.documentElement.dataset.mode === "dark" || resolvedMode === "dark" ? "dark" : "light";
  const aliasRule = "--mio-surface-2:var(--mio-surface-container);";
  return `<style id="mio-plugin-theme">:root{color-scheme:${scheme};${rules}${aliasRule}}body{color:var(--mio-text);background:transparent;}</style>`;
}

const VALID_PLUGIN_MOTION_MODES = new Set(["smooth", "expressive", "stepped", "instant"]);

function injectThemeAttrsAndHead(html: string, snippet: string, resolvedMode: "light" | "dark"): string {
  const rootDs = typeof document !== "undefined" ? document.documentElement.dataset : undefined;
  const scheme = rootDs?.mode === "dark" || resolvedMode === "dark" ? "dark" : "light";
  const rawKit = rootDs?.styleKit;
  const safeKit = rawKit && isSyntacticallySafeStyleKitId(rawKit) ? rawKit : "";
  const rawMotion = rootDs?.motionMode;
  const safeMotion = rawMotion && VALID_PLUGIN_MOTION_MODES.has(rawMotion) ? rawMotion : "";
  const dataAttrs = [
    `data-mode="${scheme}"`,
    safeKit ? `data-style-kit="${safeKit}"` : "",
    safeMotion ? `data-motion-mode="${safeMotion}"` : "",
  ]
    .filter(Boolean)
    .join(" ");

  let out = injectIntoHead(html, snippet);
  out = out.replace(/<html([^>]*)>/i, (_m, attrs: string) => {
    const cleanedAttrs = attrs.replace(
      /\s+data-(?:mode|style-kit|motion-mode)\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+)/gi,
      "",
    );
    return `<html${cleanedAttrs} ${dataAttrs}>`;
  });
  return out;
}

function injectIntoHead(html: string, snippet: string): string {
  if (/<head[\s>]/i.test(html)) {
    return html.replace(/<head([^>]*)>/i, (_m, attrs: string) => `<head${attrs}>${snippet}`);
  }
  if (/<html[\s>]/i.test(html)) {
    return html.replace(
      /<html([^>]*)>/i,
      (_m, attrs: string) => `<html${attrs}><head>${snippet}</head>`,
    );
  }
  return `<!doctype html><html><head>${snippet}</head><body>${html}</body></html>`;
}

const MAX_INLINE_PLUGIN_IMG_BYTES = 8 * 1024 * 1024;

async function bundlePluginHtml(
  client: MioBackendClient,
  pluginId: string,
  entryPath: string,
  rawHtml: string,
  isCancelled: () => boolean,
): Promise<string> {
  if (typeof DOMParser === "undefined") {
    return injectIntoHead(rawHtml, PLUGIN_UI_BRIDGE_SHIM);
  }
  const doc = new DOMParser().parseFromString(rawHtml, "text/html");

  // 1. 内联相对样式表（含 CSS 内相对 url(...) 仅做尽力保底）
  const links = Array.from(doc.querySelectorAll<HTMLLinkElement>('link[rel="stylesheet"][href]'));
  for (const link of links) {
    if (isCancelled()) return "";
    const href = link.getAttribute("href") || "";
    if (!isRelativeAssetPath(href)) continue;
    const rel = resolveRelativePath(entryPath, href);
    try {
      const css = await (await client.fetchPluginUiAsset(pluginId, rel)).text();
      if (isCancelled()) return "";
      const style = doc.createElement("style");
      style.textContent = css;
      link.replaceWith(style);
    } catch {
      // 保留原节点以免掩盖静态资源问题
    }
  }

  // 2. 内联相对脚本
  const scripts = Array.from(doc.querySelectorAll<HTMLScriptElement>("script[src]"));
  for (const script of scripts) {
    if (isCancelled()) return "";
    const src = script.getAttribute("src") || "";
    if (!isRelativeAssetPath(src)) continue;
    const rel = resolveRelativePath(entryPath, src);
    try {
      const code = await (await client.fetchPluginUiAsset(pluginId, rel)).text();
      if (isCancelled()) return "";
      const inline = doc.createElement("script");
      const type = script.getAttribute("type");
      if (type) inline.setAttribute("type", type);
      inline.textContent = code;
      script.replaceWith(inline);
    } catch {
      // 忽略缺失脚本
    }
  }

  // 3. 将相对图片转为 data: URL（在严格无 allow-same-origin 沙箱中同样可正常渲染；限制 8 MiB 防 srcDoc 内存暴涨）
  const imgs = Array.from(doc.querySelectorAll<HTMLImageElement>("img[src]"));
  for (const img of imgs) {
    if (isCancelled()) return "";
    const src = img.getAttribute("src") || "";
    if (!isRelativeAssetPath(src)) continue;
    const rel = resolveRelativePath(entryPath, src);
    try {
      const blob = await client.fetchPluginUiAsset(pluginId, rel);
      if (isCancelled()) return "";
      if (blob.size <= MAX_INLINE_PLUGIN_IMG_BYTES) {
        img.setAttribute("src", await blobToDataUrl(blob));
      }
    } catch {
      // 忽略单张图片加载失败
    }
  }

  const serialized = `<!doctype html>\n${doc.documentElement.outerHTML}`;
  return injectIntoHead(serialized, PLUGIN_UI_BRIDGE_SHIM);
}

/**
 * 插件自定义 UI 右侧原位沙箱容器：
 * 按 `manifest.ui.entry` 拉取入口 HTML、内联相对资源并注入官方 `window.mioApp.invoke` 协议桥。
 */
export function PluginUiPanel({ plugin }: PluginUiPanelProps) {
  const client = useNodeStore((s) => s.client);
  const themeSnap = useThemeStore(
    useShallow((s) => ({
      resolvedMode: s.resolvedMode,
      presetId: s.presetId,
      activeCustomColorId: s.activeCustomColorId,
      savedColorThemes: s.savedColorThemes,
      styleKitId: s.styleKitId,
      activeTuning: s.activeTuning,
    })),
  );
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const [bundledBaseHtml, setBundledBaseHtml] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pluginId = plugin.manifest.id;
  const pluginName = plugin.manifest.name || pluginId;
  const uiSpec = plugin.parsedUi ?? extractPluginUi(plugin.manifest);
  const entryPath = uiSpec?.entry?.trim().replace(/^\/+/, "") || "index.html";

  useEffect(() => {
    if (!pluginId || !client) return;
    let cancelled = false;
    setLoading(true);
    setError(null);
    setBundledBaseHtml(null);
    client
      .fetchPluginUiAsset(pluginId, entryPath)
      .then((blob) => blob.text())
      .then((text) => bundlePluginHtml(client, pluginId, entryPath, text, () => cancelled))
      .then((bundled) => {
        if (!cancelled) setBundledBaseHtml(bundled);
      })
      .catch((e) => {
        if (!cancelled) {
          setError(e instanceof Error ? e.message : `该插件未提供 ${entryPath} UI 入口`);
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [pluginId, entryPath, client]);

  const html = useMemo(() => {
    if (bundledBaseHtml === null) return null;
    void themeSnap;
    return injectThemeAttrsAndHead(
      bundledBaseHtml,
      buildThemeStyleTag(themeSnap.resolvedMode),
      themeSnap.resolvedMode,
    );
  }, [bundledBaseHtml, themeSnap]);

  useLayoutEffect(() => {
    if (!pluginId || !client || !html) return;
    let cancelled = false;
    function postIfCurrent(targetWin: Window | null, payload: unknown) {
      if (cancelled || !targetWin || iframeRef.current?.contentWindow !== targetWin) return;
      targetWin.postMessage(payload, "*");
    }
    function onMessage(ev: MessageEvent) {
      const currentWin = iframeRef.current?.contentWindow;
      if (!currentWin || ev.source !== currentWin) return;
      let raw = ev.data;
      if (typeof raw === "string") {
        try {
          raw = JSON.parse(raw);
        } catch {
          return;
        }
      }
      if (!raw || typeof raw !== "object" || !client) return;
      const msg = raw as Record<string, unknown>;

      // 1. 官方 Mio SandboxBridgeProtocol (`window.mioApp.invoke`)
      if (msg.kind === "bridge-call" && msg.cmd === "invoke" && typeof msg.reqId === "string") {
        const reqId = msg.reqId;
        const callArgs = (msg.args ?? {}) as Record<string, unknown>;
        const fn = typeof callArgs.fn === "string" ? callArgs.fn.trim() : "";
        const fnArgs =
          callArgs.args && typeof callArgs.args === "object"
            ? (callArgs.args as Record<string, unknown>)
            : {};
        if (!fn) {
          postIfCurrent(currentWin, {
            kind: "bridge-reply",
            reqId,
            ok: false,
            code: "bad-args",
            error: "缺少 fn 参数",
          });
          return;
        }
        void client
          .invokePluginUiAction(pluginId, fn, fnArgs)
          .then((result) => {
            postIfCurrent(currentWin, { kind: "bridge-reply", reqId, ok: true, result });
          })
          .catch((err) => {
            postIfCurrent(currentWin, {
              kind: "bridge-reply",
              reqId,
              ok: false,
              code: "engine-rejected",
              error: err instanceof Error ? err.message : String(err),
            });
          });
        return;
      }

      // 2. 兼容旧版 `{ type: "plugin:action", id, fn, args }` 消息
      if (msg.type === "plugin:action" && typeof msg.fn === "string" && msg.fn.trim()) {
        const fnArgs =
          msg.args && typeof msg.args === "object" ? (msg.args as Record<string, unknown>) : {};
        void client
          .invokePluginUiAction(pluginId, msg.fn.trim(), fnArgs)
          .then((result) => {
            postIfCurrent(currentWin, { id: msg.id, ok: true, result });
          })
          .catch((err) => {
            postIfCurrent(currentWin, {
              id: msg.id,
              ok: false,
              error: err instanceof Error ? err.message : String(err),
            });
          });
      }
    }
    window.addEventListener("message", onMessage);
    return () => {
      cancelled = true;
      window.removeEventListener("message", onMessage);
    };
  }, [pluginId, client, html]);

  if (loading) {
    return (
      <div className="flex items-center justify-center gap-2 py-12 text-mio-base text-[var(--mio-text-muted)]">
        <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
        <span>正在加载插件界面…</span>
      </div>
    );
  }
  if (error) {
    return (
      <div className="rounded-mio-md border-mio-hairline border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3.5 py-2.5 text-mio-sm text-[var(--mio-danger)]">
        {error}
      </div>
    );
  }
  if (html === null) return null;
  return (
    <iframe
      key={`${pluginId}-${entryPath}`}
      ref={iframeRef}
      title={pluginName}
      sandbox="allow-scripts allow-forms"
      srcDoc={html}
      className="h-[460px] w-full rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 bg-[var(--mio-surface)]"
    />
  );
}

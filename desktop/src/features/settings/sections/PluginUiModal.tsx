import { useEffect, useRef, useState } from "react";
import type { InstalledPlugin } from "@/api/configTypes";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useNodeStore } from "@/store/nodeStore";

interface PluginUiModalProps {
  plugin: InstalledPlugin | null;
  onClose: () => void;
}

/**
 * 插件自定义 UI 面板弹窗：
 * 从 `/api/v1/plugins/{id}/ui-asset?path=index.html` 拉取 HTML 并在沙箱 `<iframe>` 渲染，
 * 桥接 `postMessage` 动作到 `/api/v1/plugins/{id}/ui-action/{fn}`。
 */
export function PluginUiModal({ plugin, onClose }: PluginUiModalProps) {
  const client = useNodeStore((s) => s.client);
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const [html, setHtml] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const pluginId = plugin?.manifest?.id ?? "";
  const pluginName = plugin?.manifest?.name || pluginId;

  useEffect(() => {
    if (!plugin || !pluginId || !client) return;
    let cancelled = false;
    setLoading(true);
    setError(null);
    setHtml(null);
    client
      .fetchPluginUiAsset(pluginId, "index.html")
      .then((blob) => blob.text())
      .then((text) => {
        if (!cancelled) setHtml(text);
      })
      .catch((e) => {
        if (!cancelled) {
          setError(e instanceof Error ? e.message : "该插件未提供 index.html UI 入口");
        }
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [plugin, pluginId, client]);

  useEffect(() => {
    if (!pluginId || !client || !html) return;
    function onMessage(ev: MessageEvent) {
      if (ev.source !== iframeRef.current?.contentWindow) return;
      const msg = ev.data as {
        id?: string | number;
        type?: string;
        fn?: string;
        args?: Record<string, unknown>;
      } | null;
      if (!msg || msg.type !== "plugin:action" || !msg.fn || !client) return;
      void client
        .invokePluginUiAction(pluginId, msg.fn, msg.args ?? {})
        .then((result) => {
          iframeRef.current?.contentWindow?.postMessage(
            { id: msg.id, ok: true, result },
            "*",
          );
        })
        .catch((err) => {
          iframeRef.current?.contentWindow?.postMessage(
            { id: msg.id, ok: false, error: err instanceof Error ? err.message : String(err) },
            "*",
          );
        });
    }
    window.addEventListener("message", onMessage);
    return () => window.removeEventListener("message", onMessage);
  }, [pluginId, client, html]);

  return (
    <ModalDialog
      open={plugin !== null}
      onClose={onClose}
      maxWidthClass="max-w-[min(780px,calc(100vw-48px))]"
    >
      <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
        <div className="flex min-w-0 items-center gap-2">
          <AppIcons.Plugin className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
          <span className="truncate text-[14.5px] font-semibold text-[var(--mio-text)]">
            插件界面 · {pluginName}
          </span>
        </div>
        <IconButton label="关闭" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-4 w-4" />
        </IconButton>
      </div>

      <div className="p-4">
        {loading && (
          <div className="flex items-center justify-center gap-2 py-12 text-[13px] text-[var(--mio-text-muted)]">
            <AppIcons.Loading className="h-4 w-4 animate-spin text-[var(--mio-accent)]" />
            <span>正在加载插件界面…</span>
          </div>
        )}
        {error && (
          <div className="rounded-[12px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3.5 py-2.5 text-[12.5px] text-[var(--mio-danger)]">
            {error}
          </div>
        )}
        {!loading && !error && html !== null && (
          <iframe
            ref={iframeRef}
            title={pluginName}
            sandbox="allow-scripts"
            srcDoc={html}
            className="h-[460px] w-full rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface)]"
          />
        )}
      </div>
    </ModalDialog>
  );
}

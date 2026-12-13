import { AppIcons, Surface } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import type { McpAppResource } from "@/api/runtimeTypes";
import { useNodeStore } from "@/store/nodeStore";

interface McpAppCardProps {
  serverId: string;
  toolName: string;
  resourceUri: string;
  title?: string;
  resultJson?: string;
}

/**
 * 消息气泡内的 MCP App 沙箱卡片：
 * 按需从服务端 `/api/v1/mcp-runtime/read-resource` 读取 HTML 资源并在严格沙箱 `<iframe>` 中渲染，
 * 桥接 `postMessage` 工具调用至 `/api/v1/mcp-runtime/call-app-tool`。
 */
export function McpAppCard({
  serverId,
  toolName,
  resourceUri,
  title,
  resultJson,
}: McpAppCardProps) {
  const client = useNodeStore((s) => s.client);
  const iframeRef = useRef<HTMLIFrameElement>(null);
  const [server, setServer] = useState<McpServer | null>(null);
  const [resource, setResource] = useState<McpAppResource | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function loadApp() {
    if (!client || loading) return;
    setLoading(true);
    setError(null);
    try {
      const servers = await client.listMcpServers();
      const hit = servers.find((s) => s.id === serverId) ?? null;
      if (!hit) {
        setError(`未找到 MCP 服务（${serverId}）`);
        return;
      }
      setServer(hit);
      const res = await client.readMcpResource(hit, resourceUri);
      setResource(res);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => {
    if (!client || !server || !resource) return;
    function handleMessage(ev: MessageEvent) {
      if (ev.source !== iframeRef.current?.contentWindow) return;
      const msg = ev.data as {
        jsonrpc?: string;
        id?: string | number;
        method?: string;
        params?: { name?: string; arguments?: Record<string, unknown> };
      } | null;
      if (!msg || msg.method !== "tools/call" || !msg.params?.name || !client || !server) return;
      void client
        .callMcpAppTool(server, msg.params.name, msg.params.arguments ?? {})
        .then((result) => {
          iframeRef.current?.contentWindow?.postMessage(
            { jsonrpc: "2.0", id: msg.id, result },
            "*",
          );
        })
        .catch((err) => {
          iframeRef.current?.contentWindow?.postMessage(
            {
              jsonrpc: "2.0",
              id: msg.id,
              error: { code: -32000, message: err instanceof Error ? err.message : String(err) },
            },
            "*",
          );
        });
    }
    window.addEventListener("message", handleMessage);
    return () => window.removeEventListener("message", handleMessage);
  }, [client, server, resource]);

  return (
    <Surface slot="inset" className="my-2 overflow-hidden rounded-[14px]">
      <div className="flex items-center justify-between gap-2 border-b border-[var(--mio-border)]/60 px-3.5 py-2 text-[12px]">
        <div className="flex min-w-0 items-center gap-2">
          <AppIcons.Plugin className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
          <span className="truncate font-medium text-[var(--mio-text)]">
            {title || toolName || "MCP 应用"}
          </span>
          <span className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
            {resourceUri}
          </span>
        </div>
        <button
          type="button"
          disabled={loading || !client}
          onClick={() => void loadApp()}
          className="mio-tactile shrink-0 cursor-pointer rounded-full bg-[var(--mio-accent-soft)]/80 px-2.5 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)] disabled:opacity-45"
        >
          {loading ? "加载中…" : resource ? "刷新视图" : "打开交互视图"}
        </button>
      </div>

      {error && (
        <div className="px-3.5 py-2 text-[12px] text-[var(--mio-danger)]">{error}</div>
      )}

      {resource ? (
        <iframe
          ref={iframeRef}
          title={title || toolName || "MCP App"}
          sandbox="allow-scripts"
          srcDoc={resource.html}
          className="h-[340px] w-full border-0 bg-[var(--mio-surface)]"
        />
      ) : (
        resultJson && (
          <Surface as="pre" slot="codeBlock" className="mio-scroll-hidden m-0 max-h-[160px] select-text overflow-auto px-3.5 py-2 font-mono text-[11.5px] text-[var(--mio-text-muted)]">
            {resultJson}
          </Surface>
        )
      )}
    </Surface>
  );
}

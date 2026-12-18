import { AppIcons, Surface } from "@/designsystem";
import { useEffect, useRef, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import type { MioBackendClient } from "@/api/mioClient";
import type { McpAppResource } from "@/api/runtimeTypes";
import { useNodeStore } from "@/store/nodeStore";

interface McpAppCardProps {
  serverId: string;
  toolName: string;
  resourceUri: string;
  title?: string;
  resultJson?: string;
}

interface BoundMcpApp {
  client: MioBackendClient;
  epoch: number;
  serverId: string;
  resourceUri: string;
  server: McpServer;
  resource: McpAppResource;
}

function isPlainObject(value: unknown): value is Record<string, unknown> {
  if (typeof value !== "object" || value === null || Array.isArray(value)) return false;
  const proto = Object.getPrototypeOf(value);
  return proto === Object.prototype || proto === null;
}

/**
 * 消息气泡内的 MCP App 沙箱卡片：
 * 按需从服务端 `/api/v1/mcp-runtime/read-resource` 读取 HTML 资源并在严格沙箱 `<iframe>` 中渲染，
 * 桥接 `postMessage` 工具调用至 `/api/v1/mcp-runtime/call-app-tool`；
 * 严格按 `(client, serverId, resourceUri)` 绑定并带 epoch/cancelled 守卫，杜绝跨节点凭据与工具调用泄漏。
 */
export function McpAppCard({
  serverId,
  toolName,
  resourceUri,
  title,
  resultJson,
}: McpAppCardProps) {
  const client = useNodeStore((s) => s.client);
  const clientRef = useRef(client);
  clientRef.current = client;
  const epochRef = useRef(0);
  const iframeRef = useRef<HTMLIFrameElement>(null);

  const [boundApp, setBoundApp] = useState<BoundMcpApp | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  // 节点、服务 ID 或资源 URI 变化时立刻同步解绑旧视图，并在 effect 生命周期内递增 epoch 阻断所有在途请求
  const activeApp =
    boundApp &&
    boundApp.client === client &&
    boundApp.serverId === serverId &&
    boundApp.resourceUri === resourceUri
      ? boundApp
      : null;

  useEffect(() => {
    epochRef.current += 1;
    setBoundApp(null);
    setError(null);
    setLoading(false);
    return () => {
      epochRef.current += 1;
    };
  }, [client, serverId, resourceUri]);

  async function loadApp() {
    const activeClient = clientRef.current;
    if (!activeClient || loading) return;
    const reqEpoch = epochRef.current;
    setLoading(true);
    setError(null);
    try {
      const servers = await activeClient.listMcpServers();
      if (epochRef.current !== reqEpoch || clientRef.current !== activeClient) return;
      const hit = servers.find((s) => s.id === serverId) ?? null;
      if (!hit) {
        setError(`未找到 MCP 服务（${serverId}）`);
        return;
      }
      const res = await activeClient.readMcpResource(hit, resourceUri);
      if (epochRef.current !== reqEpoch || clientRef.current !== activeClient) return;
      setBoundApp({
        client: activeClient,
        epoch: reqEpoch,
        serverId,
        resourceUri,
        server: hit,
        resource: res,
      });
    } catch (e) {
      if (epochRef.current !== reqEpoch || clientRef.current !== activeClient) return;
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (epochRef.current === reqEpoch && clientRef.current === activeClient) {
        setLoading(false);
      }
    }
  }

  useEffect(() => {
    if (!activeApp) return;
    let cancelled = false;
    const { client: boundClient, epoch: boundEpoch, server: boundServer } = activeApp;

    function handleMessage(ev: MessageEvent) {
      if (cancelled) return;
      if (epochRef.current !== boundEpoch || clientRef.current !== boundClient) return;
      const currentWin = iframeRef.current?.contentWindow;
      if (!currentWin || ev.source !== currentWin) return;

      const raw: unknown = ev.data;
      if (!isPlainObject(raw) || raw.method !== "tools/call") return;

      const msgId =
        typeof raw.id === "string" || typeof raw.id === "number" ? raw.id : undefined;
      const params = raw.params;
      if (
        !isPlainObject(params) ||
        typeof params.name !== "string" ||
        !params.name.trim()
      ) {
        if (msgId !== undefined) {
          currentWin.postMessage(
            { jsonrpc: "2.0", id: msgId, error: { code: -32602, message: "Invalid tool name" } },
            "*",
          );
        }
        return;
      }

      const rawArgs = params.arguments;
      if (rawArgs !== undefined && !isPlainObject(rawArgs)) {
        if (msgId !== undefined) {
          currentWin.postMessage(
            {
              jsonrpc: "2.0",
              id: msgId,
              error: { code: -32602, message: "Invalid tool arguments" },
            },
            "*",
          );
        }
        return;
      }

      const toolArgs: Record<string, unknown> = rawArgs ?? {};
      const toolNameParam = params.name.trim();

      void boundClient
        .callMcpAppTool(boundServer, toolNameParam, toolArgs)
        .then((result) => {
          if (
            cancelled ||
            epochRef.current !== boundEpoch ||
            clientRef.current !== boundClient ||
            msgId === undefined
          ) {
            return;
          }
          if (iframeRef.current?.contentWindow !== currentWin) return;
          currentWin.postMessage({ jsonrpc: "2.0", id: msgId, result }, "*");
        })
        .catch((err) => {
          if (
            cancelled ||
            epochRef.current !== boundEpoch ||
            clientRef.current !== boundClient ||
            msgId === undefined
          ) {
            return;
          }
          if (iframeRef.current?.contentWindow !== currentWin) return;
          currentWin.postMessage(
            {
              jsonrpc: "2.0",
              id: msgId,
              error: { code: -32000, message: err instanceof Error ? err.message : String(err) },
            },
            "*",
          );
        });
    }

    window.addEventListener("message", handleMessage);
    return () => {
      cancelled = true;
      window.removeEventListener("message", handleMessage);
    };
  }, [activeApp]);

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
          {loading ? "加载中…" : activeApp ? "刷新视图" : "打开交互视图"}
        </button>
      </div>

      {error && (
        <div className="px-3.5 py-2 text-[12px] text-[var(--mio-danger)]">{error}</div>
      )}

      {activeApp ? (
        <iframe
          key={`${activeApp.epoch}-${serverId}-${resourceUri}`}
          ref={iframeRef}
          title={title || toolName || "MCP App"}
          sandbox="allow-scripts"
          srcDoc={activeApp.resource.html}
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

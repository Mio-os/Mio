import { useCallback, useEffect, useRef, useState } from "react";
import type { McpServer } from "@/api/configTypes";
import type {
  McpGetPromptResult,
  McpPromptItem,
  McpResourceEntry,
} from "@/api/runtimeTypes";
import {
  Badge,
  Button,
  EmptyState,
  FieldLabel,
  showToast,
  TextInput,
} from "@/designsystem";
import { validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";

function validateMcpServerEndpoint(server: McpServer): string | null {
  if (server.transport === "STDIO") {
    return server.command.trim() ? null : "请填写 STDIO 启动命令";
  }
  return validateHttpUrl(server.url, "MCP 服务 URL");
}

interface McpExtraTabProps {
  server: McpServer;
  onError: (msg: string | null) => void;
}

function formatPromptContent(content: unknown): string {
  if (typeof content === "string") return content;
  if (content && typeof content === "object") {
    const obj = content as Record<string, unknown>;
    if (typeof obj.text === "string") return obj.text;
    try {
      return JSON.stringify(content, null, 2);
    } catch {
      return String(content);
    }
  }
  return String(content ?? "");
}

export { McpSkillsTab } from "./McpSkillsTab";

/**
 * MCP 提示模板页签（`prompts/list` + `prompts/get` 原位试渲染与复制）。
 */
export function McpPromptsTab({ server, onError }: McpExtraTabProps) {
  const client = useNodeStore((s) => s.client);
  const [prompts, setPrompts] = useState<McpPromptItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [expandedName, setExpandedName] = useState<string | null>(null);
  const [argValues, setArgValues] = useState<Record<string, string>>({});
  const [rendering, setRendering] = useState(false);
  const [rendered, setRendered] = useState<McpGetPromptResult | null>(null);
  const clientRef = useRef(client);
  clientRef.current = client;
  const serverIdRef = useRef(server.id);
  serverIdRef.current = server.id;
  const loadSeqRef = useRef(0);
  const renderSeqRef = useRef(0);

  const load = useCallback(async () => {
    if (!client) return;
    const reqClient = client;
    const targetId = server.id;
    const seq = ++loadSeqRef.current;
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      setPrompts([]);
      onError(endpointErr);
      return;
    }
    setLoading(true);
    onError(null);
    try {
      const list = await reqClient.listMcpPrompts(server);
      if (seq !== loadSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setPrompts(list);
    } catch (e) {
      if (seq !== loadSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setPrompts([]);
      onError(e instanceof Error ? e.message : String(e));
    } finally {
      if (seq === loadSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        setLoading(false);
      }
    }
  }, [client, server, onError]);

  useEffect(() => {
    loadSeqRef.current += 1;
    renderSeqRef.current += 1;
    setPrompts([]);
    setExpandedName(null);
    setRendered(null);
    setArgValues({});
    setRendering(false);
    void load();
  }, [load]);

  async function handleRender(item: McpPromptItem) {
    if (!client || rendering) return;
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      onError(endpointErr);
      return;
    }
    const reqClient = client;
    const targetId = server.id;
    const seq = ++renderSeqRef.current;
    setRendering(true);
    onError(null);
    try {
      const res = await reqClient.getMcpPrompt(server, item.name, argValues);
      if (seq !== renderSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setRendered(res);
    } catch (e) {
      if (seq === renderSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (seq === renderSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        setRendering(false);
      }
    }
  }

  function handleCopyRendered() {
    if (!rendered) return;
    const text = rendered.messages
      .map((m) => `[${m.role}]\n${formatPromptContent(m.content)}`)
      .join("\n\n");
    void navigator.clipboard.writeText(text).then(
      () => showToast("已复制渲染后的提示模板", "success"),
      () => showToast("复制失败", "error"),
    );
  }

  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex items-center justify-between">
        <span className="text-[12px] text-[var(--mio-text-muted)]">
          已发现提示模板（{prompts.length}）
        </span>
        <Button size="sm" variant="secondary" disabled={loading} onClick={() => void load()}>
          {loading ? "拉取中…" : "刷新模板"}
        </Button>
      </div>

      {prompts.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        prompts.map((item) => {
          const open = expandedName === item.name;
          return (
            <div
              key={item.name}
              className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                    {item.name}
                  </div>
                  {item.description && (
                    <div className="mt-0.5 text-[12px] text-[var(--mio-text-muted)]">
                      {item.description}
                    </div>
                  )}
                  {item.arguments.length > 0 && (
                    <div className="mt-1.5 flex flex-wrap gap-1">
                      {item.arguments.map((arg) => (
                        <Badge key={arg.name} tone={arg.required ? "accent" : "neutral"} mono>
                          {arg.name}
                          {arg.required ? "*" : ""}
                        </Badge>
                      ))}
                    </div>
                  )}
                </div>
                <Button
                  size="sm"
                  variant="secondary"
                  onClick={() => {
                    if (open) {
                      setExpandedName(null);
                    } else {
                      setExpandedName(item.name);
                      setArgValues({});
                      setRendered(null);
                    }
                  }}
                >
                  {open ? "收起" : "试渲染"}
                </Button>
              </div>

              {open && (
                <div className="mt-3 flex flex-col gap-2.5 border-t border-[var(--mio-hairline)] pt-3">
                  {item.arguments.map((arg) => (
                    <FieldLabel
                      key={arg.name}
                      label={`${arg.name}${arg.required ? " *" : ""}`}
                      hint={arg.description || undefined}
                    >
                      <TextInput
                        value={argValues[arg.name] ?? ""}
                        onChange={(e) =>
                          setArgValues((prev) => ({ ...prev, [arg.name]: e.target.value }))
                        }
                        placeholder={`输入 ${arg.name}`}
                      />
                    </FieldLabel>
                  ))}
                  <div className="flex justify-end gap-2">
                    {rendered && (
                      <Button size="sm" variant="secondary" onClick={handleCopyRendered}>
                        复制结果
                      </Button>
                    )}
                    <Button
                      size="sm"
                      variant="primary"
                      disabled={rendering}
                      onClick={() => void handleRender(item)}
                    >
                      {rendering ? "渲染中…" : "拉取渲染结果"}
                    </Button>
                  </div>
                  {rendered && (
                    <div className="flex flex-col gap-2 rounded-[10px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-2.5">
                      {rendered.messages.map((msg, i) => (
                        <div key={i} className="flex flex-col gap-1">
                          <Badge tone="outline" mono>
                            {msg.role}
                          </Badge>
                          <pre className="mio-scroll-hidden max-h-[200px] overflow-auto whitespace-pre-wrap break-words font-mono text-[11.5px] text-[var(--mio-text)]">
                            {formatPromptContent(msg.content)}
                          </pre>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}
            </div>
          );
        })
      )}
    </div>
  );
}

/**
 * MCP 资源清单页签（`resources/list` + `resources/read` 原位只读预览）。
 */
export function McpResourcesTab({ server, onError }: McpExtraTabProps) {
  const client = useNodeStore((s) => s.client);
  const [resources, setResources] = useState<McpResourceEntry[]>([]);
  const [loading, setLoading] = useState(false);
  const [previewUri, setPreviewUri] = useState<string | null>(null);
  const [previewBody, setPreviewBody] = useState<string>("");
  const [readingUri, setReadingUri] = useState<string | null>(null);
  const clientRef = useRef(client);
  clientRef.current = client;
  const serverIdRef = useRef(server.id);
  serverIdRef.current = server.id;
  const loadSeqRef = useRef(0);
  const readSeqRef = useRef(0);

  const load = useCallback(async () => {
    if (!client) return;
    const reqClient = client;
    const targetId = server.id;
    const seq = ++loadSeqRef.current;
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      setResources([]);
      onError(endpointErr);
      return;
    }
    setLoading(true);
    onError(null);
    try {
      const list = await reqClient.listMcpResources(server);
      if (seq !== loadSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setResources(list);
    } catch (e) {
      if (seq !== loadSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setResources([]);
      onError(e instanceof Error ? e.message : String(e));
    } finally {
      if (seq === loadSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        setLoading(false);
      }
    }
  }, [client, server, onError]);

  useEffect(() => {
    loadSeqRef.current += 1;
    readSeqRef.current += 1;
    setResources([]);
    setPreviewUri(null);
    setPreviewBody("");
    setReadingUri(null);
    void load();
  }, [load]);

  async function handleRead(uri: string) {
    if (!client) return;
    if (previewUri === uri) {
      setPreviewUri(null);
      return;
    }
    const endpointErr = validateMcpServerEndpoint(server);
    if (endpointErr) {
      onError(endpointErr);
      return;
    }
    const reqClient = client;
    const targetId = server.id;
    const seq = ++readSeqRef.current;
    setReadingUri(uri);
    onError(null);
    try {
      const res = await reqClient.readMcpResource(server, uri);
      if (seq !== readSeqRef.current || clientRef.current !== reqClient || serverIdRef.current !== targetId) return;
      setPreviewUri(uri);
      setPreviewBody(res.html || "（空内容）");
    } catch (e) {
      if (seq === readSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        onError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (seq === readSeqRef.current && clientRef.current === reqClient && serverIdRef.current === targetId) {
        setReadingUri(null);
      }
    }
  }

  return (
    <div className="flex flex-col gap-2.5">
      <div className="flex items-center justify-between">
        <span className="text-[12px] text-[var(--mio-text-muted)]">
          已暴露资源（{resources.length}）
        </span>
        <Button size="sm" variant="secondary" disabled={loading} onClick={() => void load()}>
          {loading ? "拉取中…" : "刷新资源"}
        </Button>
      </div>

      {resources.length === 0 ? (
        <EmptyState className="py-8" />
      ) : (
        resources.map((res) => {
          const open = previewUri === res.uri;
          return (
            <div
              key={res.uri}
              className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 p-3"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="text-[12.5px] font-semibold text-[var(--mio-text)]">
                      {res.name}
                    </span>
                    {res.mimeType && (
                      <Badge tone="neutral" mono>
                        {res.mimeType}
                      </Badge>
                    )}
                  </div>
                  <div className="mt-0.5 truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {res.uri}
                  </div>
                  {res.description && (
                    <div className="mt-1 text-[12px] text-[var(--mio-text-muted)]">
                      {res.description}
                    </div>
                  )}
                </div>
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={readingUri === res.uri}
                  onClick={() => void handleRead(res.uri)}
                >
                  {readingUri === res.uri ? "读取中…" : open ? "收起" : "预览"}
                </Button>
              </div>
              {open && (
                <pre className="mio-scroll-hidden mt-2.5 max-h-[260px] overflow-auto whitespace-pre-wrap break-words rounded-[10px] border border-[var(--mio-hairline)] bg-[var(--mio-field-bg)] p-2.5 font-mono text-[11.5px] text-[var(--mio-text)]">
                  {previewBody}
                </pre>
              )}
            </div>
          );
        })
      )}
    </div>
  );
}

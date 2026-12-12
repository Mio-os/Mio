import { useEffect, useRef, useState } from "react";
import type { McpServer, McpTransport, ToolCatalogItem } from "@/api/configTypes";
import type { McpOAuthState, McpRuntimeSnapshot } from "@/api/runtimeTypes";
import { CardGroup } from "@/designsystem/components/CardGroup";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { TactileSwitch } from "@/designsystem/components/TactileSwitch";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import {
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  PRIMARY_BTN_CLS,
  StatusBanner,
  showToast,
} from "@/designsystem";
import { useNodeStore } from "@/store/nodeStore";
import { McpOAuthDialog, McpToolsDialog, type McpOAuthDraft } from "./McpOAuthModal";

interface McpServersPanelProps {
  createSignal: number;
  onChanged?: () => void;
}

function statusPillStyle(state: string): { label: string; cls: string } {
  const s = state.toLowerCase();
  if (s === "connected") {
    return {
      label: "已连通",
      cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-success)]",
    };
  }
  if (s === "checking") {
    return {
      label: "探测中",
      cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]",
    };
  }
  if (s === "failed") {
    return {
      label: "连接失败",
      cls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]",
    };
  }
  return {
    label: "未探测",
    cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]",
  };
}

/**
 * 设置 → MCP 服务全量管理面板：
 * 实时状态探测、工具目录刷新与列表预览、长任务模式开关、Headers/Args 编辑与 OAuth 2.1 授权闭环。
 */
export function McpServersPanel({ createSignal, onChanged }: McpServersPanelProps) {
  const client = useNodeStore((s) => s.client);
  const [servers, setServers] = useState<McpServer[]>([]);
  const [snapshot, setSnapshot] = useState<McpRuntimeSnapshot>({
    connectionStates: {},
    serverStatuses: {},
    cachedToolCounts: {},
    cachedTools: [],
  });
  const [oauthState, setOauthState] = useState<McpOAuthState>({ authorizedServerIds: [] });
  const [deleteTarget, setDeleteTarget] = useState<McpServer | null>(null);
  const [longTaskIds, setLongTaskIds] = useState<Set<string>>(new Set());
  const [checkingId, setCheckingId] = useState<string | null>(null);
  const [refreshingAll, setRefreshingAll] = useState(false);

  const [editing, setEditing] = useState<McpServer | null>(null);
  const [argsDraft, setArgsDraft] = useState("");
  const [toolsDialog, setToolsDialog] = useState<{ server: McpServer; tools: ToolCatalogItem[] } | null>(null);
  const [oauthDialog, setOauthDialog] = useState<McpOAuthDraft | null>(null);

  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);

  async function reload() {
    if (!client) return;
    const [m, snap, oauth, settings] = await Promise.all([
      client.listMcpServers(),
      client.getMcpRuntimeSnapshot().catch(() => ({
        connectionStates: {},
        serverStatuses: {},
        cachedToolCounts: {},
        cachedTools: [],
      })),
      client.getMcpOAuthState().catch(() => ({ authorizedServerIds: [] })),
      client.getToolSettings().catch(() => null),
    ]);
    setServers(m);
    setSnapshot(snap);
    setOauthState(oauth);
    setLongTaskIds(new Set(settings?.mcpLongTaskServerIds ?? []));
  }

  useEffect(() => {
    if (!client) return;
    reload().catch((e) => setError(String(e)));
  }, [client]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setEditing({
        id: `mcp-${Date.now()}`,
        name: "",
        transport: "HTTP",
        url: "",
        command: "",
        args: [],
        headersJson: "",
        enabled: true,
      });
      setArgsDraft("");
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return null;

  function openEditor(s: McpServer) {
    setEditing({ ...s });
    setArgsDraft((s.args ?? []).join(" "));
  }

  async function handleSaveServer() {
    if (!client || !editing || !editing.name.trim()) return;
    setError(null);
    setNotice(null);
    if (editing.transport !== "STDIO" && editing.headersJson.trim()) {
      try {
        const parsed = JSON.parse(editing.headersJson.trim());
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          setError("自定义请求头必须是合法 JSON 对象（例如 {\"Authorization\": \"Bearer ...\"}）");
          return;
        }
      } catch (e) {
        setError(`自定义请求头 JSON 格式错误：${e instanceof Error ? e.message : String(e)}`);
        return;
      }
    }
    try {
      const payload: McpServer = {
        ...editing,
        name: editing.name.trim(),
        url: editing.transport === "STDIO" ? "" : editing.url.trim(),
        command: editing.transport === "STDIO" ? editing.command.trim() : "",
        args:
          editing.transport === "STDIO"
            ? argsDraft
                .trim()
                .split(/\s+/)
                .filter(Boolean)
            : [],
      };
      await client.upsertMcpServer(payload);
      await client.invalidateMcpServer(payload.id).catch(() => {});
      setEditing(null);
      await reload();
      onChanged?.();
      setNotice("MCP 服务配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleCheckAndDiscover(s: McpServer) {
    if (!client) return;
    setCheckingId(s.id);
    setError(null);
    setNotice(null);
    try {
      const snap = await client.checkMcpServer(s);
      setSnapshot(snap);
      const st = snap.serverStatuses[s.id];
      const conn = snap.connectionStates[s.id] ?? "";
      if (conn.toLowerCase() === "connected") {
        const tools = await client.listMcpServerTools(s).catch(() => []);
        await reload();
        onChanged?.();
        setToolsDialog({ server: s, tools });
        showToast(`${s.name} 已连通，发现 ${tools.length} 件工具`, "success");
      } else {
        setError(st?.errorMessage || `${s.name} 探测未连通（状态：${conn || "未知"}）`);
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setCheckingId(null);
    }
  }

  async function handleRefreshAllCatalog() {
    if (!client) return;
    setRefreshingAll(true);
    setError(null);
    try {
      const enabledIds = servers.filter((s) => s.enabled).map((s) => s.id);
      const tools = await client.refreshMcpCatalog(enabledIds);
      await reload();
      onChanged?.();
      setNotice(`已刷新全部 MCP 工具目录（共 ${tools.length} 件）`);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    } finally {
      setRefreshingAll(false);
    }
  }

  async function handleToggleLongTask(serverId: string, enabled: boolean) {
    if (!client) return;
    try {
      await client.setMcpLongTask(serverId, enabled);
      setLongTaskIds((prev) => {
        const next = new Set(prev);
        if (enabled) next.add(serverId);
        else next.delete(serverId);
        return next;
      });
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function openOAuth(server: McpServer) {
    if (!client) return;
    setError(null);
    const st = snapshot.serverStatuses[server.id];
    let authorizeUrl = "";
    try {
      authorizeUrl = await client.startMcpOAuth(server, st?.authChallenge ?? null);
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
    setOauthDialog({ server, authorizeUrl, callbackUri: "", manualToken: "" });
  }

  async function handleOAuthCallback() {
    if (!client || !oauthDialog?.callbackUri.trim()) return;
    try {
      const res = await client.submitMcpOAuthCallback(oauthDialog.callbackUri.trim());
      if (res.success) {
        showToast("OAuth 授权已完成", "success");
        setOauthDialog(null);
        await reload();
      } else {
        setError(res.errorMessage || "回调处理失败");
      }
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleSaveManualOAuthToken() {
    if (!client || !oauthDialog) return;
    try {
      await client.setMcpOAuthToken(
        oauthDialog.server.id,
        oauthDialog.manualToken.trim() || null,
      );
      showToast(oauthDialog.manualToken.trim() ? "已写入 OAuth Token" : "已清除 OAuth Token", "success");
      setOauthDialog(null);
      await reload();
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <StatusBanner error={error} notice={notice} />

      <CardGroup
        title={`MCP 服务（${servers.length}）`}
        titleAction={
          servers.length > 0 ? (
            <button
              type="button"
              disabled={refreshingAll}
              onClick={() => void handleRefreshAllCatalog()}
              className={GHOST_BTN_CLS}
            >
              {refreshingAll ? "刷新中…" : "刷新全部工具"}
            </button>
          ) : undefined
        }
        padding="list"
        divided
      >
        {servers.length === 0 ? (
          <EmptyState className="py-8" />
        ) : (
          servers.map((s) => {
            const connState = snapshot.connectionStates[s.id] ?? "Idle";
            const statusInfo = snapshot.serverStatuses[s.id];
            const toolCount = snapshot.cachedToolCounts[s.id] ?? 0;
            const pill = statusPillStyle(checkingId === s.id ? "checking" : connState);
            const isAuthed = oauthState.authorizedServerIds.includes(s.id);
            const longTask = longTaskIds.has(s.id);
            return (
              <div key={s.id} className="flex flex-col gap-2 px-4 py-3">
                <div className="flex items-center justify-between gap-2">
                  <div className="flex min-w-0 items-center gap-2.5">
                    <AppIcons.Plugin className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="truncate text-[13.5px] font-medium text-[var(--mio-text)]">
                          {s.name}
                        </span>
                        <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                          {s.transport}
                        </span>
                        <span className={`rounded-full px-2 py-0.5 text-[10.5px] font-medium ${pill.cls}`}>
                          {pill.label}
                        </span>
                        {toolCount > 0 && (
                          <button
                            type="button"
                            onClick={() => {
                              const cached = snapshot.cachedTools.filter(
                                (t) => t.source === s.id || t.group === s.id || t.source === `mcp:${s.id}`,
                              );
                              setToolsDialog({
                                server: s,
                                tools: cached.length > 0 ? cached : snapshot.cachedTools,
                              });
                            }}
                            className="mio-tactile cursor-pointer rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-accent)]"
                          >
                            {toolCount} 件工具
                          </button>
                        )}
                        {isAuthed && (
                          <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2 py-0.5 text-[10.5px] text-[var(--mio-accent-soft-fg)]">
                            OAuth 已授权
                          </span>
                        )}
                      </div>
                      <div className="mt-0.5 truncate font-mono text-[11.5px] text-[var(--mio-text-muted)]">
                        {s.url || [s.command, ...(s.args ?? [])].filter(Boolean).join(" ")}
                      </div>
                      {statusInfo?.errorMessage && (
                        <div className="mt-0.5 truncate text-[11px] text-[var(--mio-danger)]">
                          {statusInfo.errorMessage}
                        </div>
                      )}
                    </div>
                  </div>

                  <div className="flex shrink-0 items-center gap-1.5">
                    <button
                      type="button"
                      disabled={checkingId === s.id}
                      onClick={() => void handleCheckAndDiscover(s)}
                      className={GHOST_BTN_CLS}
                    >
                      {checkingId === s.id ? "探测中…" : "探测"}
                    </button>
                    {s.transport !== "STDIO" && (
                      <button
                        type="button"
                        onClick={() => void openOAuth(s)}
                        className={GHOST_BTN_CLS}
                      >
                        OAuth
                      </button>
                    )}
                    <IconButton label="编辑 MCP" size="sm" onClick={() => openEditor(s)}>
                      <AppIcons.Edit className="h-3.5 w-3.5" />
                    </IconButton>
                    <TactileSwitch
                      checked={s.enabled}
                      onChange={(enabled) =>
                        void client.upsertMcpServer({ ...s, enabled }).then(() => reload())
                      }
                      label={s.name}
                    />
                    <IconButton
                      label="删除 MCP"
                      size="sm"
                      danger
                      onClick={() => setDeleteTarget(s)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  </div>
                </div>

                <div className="flex items-center justify-between gap-2 pl-7 text-[11.5px] text-[var(--mio-text-muted)]">
                  <span>长任务异步模式（超时自动转后台跟踪）</span>
                  <TactileSwitch
                    checked={longTask}
                    onChange={(v) => void handleToggleLongTask(s.id, v)}
                    label={`${s.name} 长任务模式`}
                  />
                </div>
              </div>
            );
          })
        )}
      </CardGroup>

      {/* 新建 / 编辑 MCP 服务弹窗 */}
      <ModalDialog open={editing !== null} onClose={() => setEditing(null)} maxWidthClass="max-w-[480px]">
        {editing && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {servers.some((x) => x.id === editing.id) ? "编辑 MCP 服务" : "新建 MCP 服务"}
              </span>
              <IconButton label="关闭" size="sm" onClick={() => setEditing(null)}>
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            </div>
            <div className="flex flex-col gap-3.5 p-5">
              <FieldLabel label="名称">
                <input
                  autoFocus
                  value={editing.name}
                  onChange={(e) => setEditing({ ...editing, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>
              <FieldLabel label="传输协议">
                <select
                  value={editing.transport}
                  onChange={(e) => setEditing({ ...editing, transport: e.target.value as McpTransport })}
                  className={FIELD_CLS}
                >
                  <option value="HTTP">HTTP (Streamable)</option>
                  <option value="SSE">SSE</option>
                  <option value="STDIO">STDIO（本机命令）</option>
                </select>
              </FieldLabel>
              {editing.transport === "STDIO" ? (
                <>
                  <FieldLabel label="启动命令">
                    <input
                      value={editing.command}
                      onChange={(e) => setEditing({ ...editing, command: e.target.value })}
                      placeholder="npx"
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                  <FieldLabel label="命令参数（空格分隔）">
                    <input
                      value={argsDraft}
                      onChange={(e) => setArgsDraft(e.target.value)}
                      placeholder="-y @modelcontextprotocol/server-filesystem D:/work"
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                </>
              ) : (
                <>
                  <FieldLabel label="服务 URL">
                    <input
                      value={editing.url}
                      onChange={(e) => setEditing({ ...editing, url: e.target.value })}
                      placeholder="http://127.0.0.1:3100/mcp"
                      className={`${FIELD_CLS} font-mono`}
                    />
                  </FieldLabel>
                  <FieldLabel label="自定义请求头 JSON（可选）">
                    <textarea
                      rows={2}
                      value={editing.headersJson}
                      onChange={(e) => setEditing({ ...editing, headersJson: e.target.value })}
                      placeholder='{"Authorization": "Bearer ..."}'
                      className={`${FIELD_CLS} resize-y font-mono text-[12px]`}
                    />
                  </FieldLabel>
                </>
              )}
              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => setEditing(null)} className={GHOST_BTN_CLS}>
                  取消
                </button>
                <button
                  type="button"
                  disabled={!editing.name.trim() || !(editing.url.trim() || editing.command.trim())}
                  onClick={() => void handleSaveServer()}
                  className={PRIMARY_BTN_CLS}
                >
                  保存
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>

      <McpToolsDialog data={toolsDialog} onClose={() => setToolsDialog(null)} />

      <McpOAuthDialog
        draft={oauthDialog}
        onChange={setOauthDialog}
        onClose={() => setOauthDialog(null)}
        onSubmitCallback={() => void handleOAuthCallback()}
        onSaveManualToken={() => void handleSaveManualOAuthToken()}
        onClearOAuth={() => {
          if (!oauthDialog) return;
          void client.clearMcpOAuth(oauthDialog.server.id).then(() => {
            showToast("已清除该服务 OAuth 凭据", "info");
            setOauthDialog(null);
            return reload();
          });
        }}
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除 MCP 服务？"
        description={
          deleteTarget ? `确定删除 MCP 服务「${deleteTarget.name}」及其缓存工具？` : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const target = deleteTarget;
          setDeleteTarget(null);
          await client.deleteMcpServer(target.id);
          onChanged?.();
          await reload();
        }}
      />
    </div>
  );
}

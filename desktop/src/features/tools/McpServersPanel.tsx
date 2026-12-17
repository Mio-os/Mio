import { useEffect, useRef, useState } from "react";
import type { McpServer, McpTransport, ToolCatalogItem } from "@/api/configTypes";
import type { McpOAuthState, McpRuntimeSnapshot } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EmptyState,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  Select,
  showToast,
  StatusBanner,
  TactileSwitch,
  TextArea,
  TextInput,
  type SegmentedOption,
} from "@/designsystem";
import { validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { McpPromptsTab, McpResourcesTab, McpSkillsTab } from "./McpExtrasTabs";
import { McpOAuthPanel } from "./McpOAuthPanel";

type McpDetailTab = "config" | "tools" | "prompts" | "resources" | "skills" | "oauth";

interface McpServersPanelProps {
  createSignal: number;
  onChanged?: () => void;
}

function statusPillStyle(state: string): { label: string; cls: string } {
  const s = state.toLowerCase();
  if (s === "connected") {
    return { label: "已连通", cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-success)]" };
  }
  if (s === "checking") {
    return { label: "探测中", cls: "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent)]" };
  }
  if (s === "failed") {
    return { label: "失败", cls: "bg-[var(--mio-danger-soft)] text-[var(--mio-danger)]" };
  }
  return { label: "未探测", cls: "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]" };
}

/**
 * 工具集合 · MCP 服务（主从双栏 + 右主区分段原位承载配置/工具清单/OAuth 2.1，零编辑弹窗）。
 */
export function McpServersPanel({ createSignal, onChanged }: McpServersPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("mcp", "mcp_runtime", "tools");
  const [servers, setServers] = useState<McpServer[]>([]);
  const [snapshot, setSnapshot] = useState<McpRuntimeSnapshot>({
    connectionStates: {},
    serverStatuses: {},
    cachedToolCounts: {},
    cachedTools: [],
  });
  const [oauthState, setOauthState] = useState<McpOAuthState>({ authorizedServerIds: [] });
  const [longTaskIds, setLongTaskIds] = useState<Set<string>>(new Set());
  const [draft, setDraft] = useState<McpServer | null>(null);
  const [argsDraft, setArgsDraft] = useState("");
  const [detailTab, setDetailTab] = useState<McpDetailTab>("config");
  const [discoveredTools, setDiscoveredTools] = useState<ToolCatalogItem[]>([]);

  const [checkingId, setCheckingId] = useState<string | null>(null);
  const [refreshingAll, setRefreshingAll] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<McpServer | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);

  function selectServer(s: McpServer, snap?: McpRuntimeSnapshot) {
    setDraft({ ...s });
    setArgsDraft((s.args ?? []).join(" "));
    setDetailTab("config");
    const activeSnap = snap ?? snapshot;
    const cached = activeSnap.cachedTools.filter(
      (t) => t.source === s.id || t.group === s.id || t.source === `mcp:${s.id}`,
    );
    setDiscoveredTools(cached);
    setNotice(null);
    setError(null);
  }

  async function reload(preferId?: string | null, preserveUi = false) {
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
    const targetId = preferId === undefined ? draft?.id : preferId;
    const matched = m.find((x) => x.id === targetId) ?? m[0] ?? null;
    if (preserveUi) {
      if (draft && !servers.some((x) => x.id === draft.id)) return;
      if (matched && draft?.id === matched.id) {
        setDiscoveredTools(
          snap.cachedTools.filter(
            (t) => t.source === matched.id || t.group === matched.id || t.source === `mcp:${matched.id}`,
          ),
        );
        return;
      }
    }
    if (matched) selectServer(matched, snap);
    else setDraft(null);
  }

  useEffect(() => {
    if (!client) return;
    reload(null).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [client]);

  useEffect(() => {
    if (!client || scopeRev === 0) return;
    reload(undefined, true).catch((e) => setError(e instanceof Error ? e.message : String(e)));
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draft && servers.some((x) => x.id === draft.id)) {
        prevSavedIdRef.current = draft.id;
      }
      setDraft({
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
      setDetailTab("config");
      setDiscoveredTools([]);
      setNotice(null);
      setError(null);
    }
    lastSignalRef.current = createSignal;
  }, [createSignal]);

  if (!client) return null;

  const isSaved = Boolean(draft && servers.some((x) => x.id === draft.id));
  const detailTabs: SegmentedOption<McpDetailTab>[] = [
    { value: "config", label: "服务配置" },
    { value: "tools", label: `工具${discoveredTools.length > 0 ? ` (${discoveredTools.length})` : ""}` },
    ...(isSaved
      ? [
          { value: "prompts" as const, label: "提示模板" },
          { value: "resources" as const, label: "资源" },
          { value: "skills" as const, label: "技能" },
        ]
      : []),
    ...(draft && draft.transport !== "STDIO" ? [{ value: "oauth" as const, label: "OAuth" }] : []),
  ];

  function handleCancelDraft() {
    setError(null);
    setNotice(null);
    const prev =
      (prevSavedIdRef.current && servers.find((x) => x.id === prevSavedIdRef.current)) ||
      servers[0] ||
      null;
    if (prev) selectServer(prev);
    else setDraft(null);
  }

  async function handleSaveServer() {
    if (!client || !draft) return;
    setError(null);
    setNotice(null);
    if (!draft.name.trim()) {
      setError("请填写 MCP 服务名称");
      return;
    }
    if (draft.transport === "STDIO") {
      if (!draft.command.trim()) {
        setError("请填写 STDIO 启动命令");
        return;
      }
    } else {
      const urlErr = validateHttpUrl(draft.url, "MCP 服务 URL");
      if (urlErr) {
        setError(urlErr);
        return;
      }
    }
    if (draft.transport !== "STDIO" && draft.headersJson.trim()) {
      try {
        const parsed = JSON.parse(draft.headersJson.trim());
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
          setError('自定义请求头必须是合法 JSON 对象（例如 {"Authorization": "Bearer ..."}）');
          return;
        }
      } catch (e) {
        setError(`自定义请求头 JSON 格式错误：${e instanceof Error ? e.message : String(e)}`);
        return;
      }
    }
    try {
      const payload: McpServer = {
        ...draft,
        name: draft.name.trim(),
        url: draft.transport === "STDIO" ? "" : draft.url.trim(),
        command: draft.transport === "STDIO" ? draft.command.trim() : "",
        args: draft.transport === "STDIO" ? argsDraft.trim().split(/\s+/).filter(Boolean) : [],
      };
      await client.upsertMcpServer(payload);
      await client.invalidateMcpServer(payload.id).catch(() => {});
      await reload(payload.id);
      onChanged?.();
      setNotice("MCP 服务配置已保存");
    } catch (e) {
      setError(e instanceof Error ? e.message : String(e));
    }
  }

  async function handleCheckAndDiscover(s: McpServer) {
    if (!client) return;
    if (s.transport !== "STDIO") {
      const urlErr = validateHttpUrl(s.url, "MCP 服务 URL");
      if (urlErr) {
        setError(urlErr);
        setNotice(null);
        return;
      }
    } else if (!s.command.trim()) {
      setError("请填写 STDIO 启动命令");
      setNotice(null);
      return;
    }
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
        setDiscoveredTools(tools);
        setDetailTab("tools");
        onChanged?.();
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

  return (
    <div className="flex flex-col gap-3.5">
      <StatusBanner
        error={error}
        notice={notice}
        onDismiss={() => {
          setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        leftWidth={288}
        listTitle={`MCP 服务（${servers.length}）`}
        emptyIcon="Plugin"
        listTitleAction={
          servers.length > 0 ? (
            <button
              type="button"
              disabled={refreshingAll}
              onClick={() => {
                setRefreshingAll(true);
                const enabledIds = servers.filter((s) => s.enabled).map((s) => s.id);
                void client
                  .refreshMcpCatalog(enabledIds)
                  .then((tools) => {
                    onChanged?.();
                    setNotice(`已刷新全部 MCP 工具目录（共 ${tools.length} 件）`);
                    return reload(undefined, true);
                  })
                  .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                  .finally(() => setRefreshingAll(false));
              }}
              className="mio-tactile cursor-pointer whitespace-nowrap text-[11.5px] font-medium text-[var(--mio-accent)] disabled:opacity-50"
            >
              {refreshingAll ? "刷新中…" : "刷新目录"}
            </button>
          ) : undefined
        }
        listEmpty={servers.length === 0}
        listContent={servers.map((s) => {
          const connState = snapshot.connectionStates[s.id] ?? "Idle";
          const pill = statusPillStyle(checkingId === s.id ? "checking" : connState);
          const count = snapshot.cachedToolCounts[s.id] ?? 0;
          return (
            <ListRow
              key={s.id}
              appearance="grouped"
              active={draft?.id === s.id}
              dimmed={!s.enabled}
              onClick={() => selectServer(s)}
              leading={<AppIcons.Plugin className="h-[18px] w-[18px] text-[var(--mio-accent)]" />}
              title={s.name}
              badge={
                <span className={`rounded-full px-1.5 py-0.5 text-[10px] font-medium ${pill.cls}`}>
                  {pill.label}
                </span>
              }
              subtitle={`${s.transport} · ${count} 件工具`}
            />
          );
        })}
        detailContent={
          !draft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-3.5">
              <DetailPanelHeader
                leading={<AppIcons.Plugin className="h-5 w-5 text-[var(--mio-accent)]" />}
                title={draft.name.trim() || "新建 MCP 服务"}
                subtitle={
                  <span className="font-mono">
                    {draft.url || [draft.command, argsDraft].filter(Boolean).join(" ") || draft.transport}
                  </span>
                }
                actions={
                  <SegmentedPill
                    value={detailTab}
                    options={detailTabs}
                    onChange={setDetailTab}
                    size="sm"
                  />
                }
              />

              {detailTab === "config" && (
                <>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    <FieldLabel label="名称">
                      <TextInput
                        value={draft.name}
                        onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                      />
                    </FieldLabel>
                    <FieldLabel label="传输协议">
                      <Select
                        value={draft.transport}
                        onChange={(e) =>
                          setDraft({ ...draft, transport: e.target.value as McpTransport })
                        }
                      >
                        <option value="HTTP">HTTP (Streamable)</option>
                        <option value="SSE">SSE</option>
                        <option value="STDIO">STDIO（本机命令）</option>
                      </Select>
                    </FieldLabel>
                  </div>

                  {draft.transport === "STDIO" ? (
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                      <FieldLabel label="启动命令">
                        <TextInput
                          value={draft.command}
                          onChange={(e) => setDraft({ ...draft, command: e.target.value })}
                          placeholder="npx"
                          mono
                        />
                      </FieldLabel>
                      <FieldLabel label="命令参数（空格分隔）">
                        <TextInput
                          value={argsDraft}
                          onChange={(e) => setArgsDraft(e.target.value)}
                          placeholder="-y @modelcontextprotocol/server-filesystem D:/work"
                          mono
                        />
                      </FieldLabel>
                    </div>
                  ) : (
                    <>
                      <FieldLabel label="服务 URL">
                        <TextInput
                          value={draft.url}
                          onChange={(e) => setDraft({ ...draft, url: e.target.value })}
                          placeholder="http://127.0.0.1:3100/mcp"
                          mono
                        />
                      </FieldLabel>
                      <FieldLabel label="自定义请求头 JSON（可选）">
                        <TextArea
                          rows={2}
                          value={draft.headersJson}
                          onChange={(e) => setDraft({ ...draft, headersJson: e.target.value })}
                          placeholder='{"Authorization": "Bearer ..."}'
                          mono className="text-[12px]"
                        />
                      </FieldLabel>
                    </>
                  )}

                  <div className="flex flex-col gap-2.5 rounded-[12px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/30 px-3.5 py-2.5">
                    <div className="flex items-center justify-between gap-2 text-[12.5px]">
                      <span className="text-[var(--mio-text)]">启用此 MCP 服务</span>
                      <TactileSwitch
                        checked={draft.enabled}
                        onChange={(enabled) => setDraft({ ...draft, enabled })}
                        label="启用此 MCP 服务"
                      />
                    </div>
                    {isSaved && (
                      <div className="flex items-center justify-between gap-2 text-[12px] text-[var(--mio-text-muted)]">
                        <span>长任务异步模式（超时自动转后台跟踪）</span>
                        <TactileSwitch
                          checked={longTaskIds.has(draft.id)}
                          onChange={(v) =>
                            void client
                              .setMcpLongTask(draft.id, v)
                              .then(() =>
                                setLongTaskIds((prev) => {
                                  const next = new Set(prev);
                                  if (v) next.add(draft.id);
                                  else next.delete(draft.id);
                                  return next;
                                }),
                              )
                              .catch((e) => setError(e instanceof Error ? e.message : String(e)))
                          }
                          label="长任务异步模式"
                        />
                      </div>
                    )}
                  </div>

                  {isSaved && snapshot.serverStatuses[draft.id]?.errorMessage && (
                    <div className="rounded-[10px] border border-[var(--mio-danger)]/35 bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
                      {snapshot.serverStatuses[draft.id].errorMessage}
                    </div>
                  )}

                  <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                    <div>
                      {isSaved && (
                        <Button
                          onClick={() => setDeleteTarget(draft)}
                          variant="danger"
                        >
                          删除服务
                        </Button>
                      )}
                    </div>
                    <div className="flex items-center gap-2">
                      {!isSaved && (
                        <Button onClick={handleCancelDraft} variant="secondary">
                          取消
                        </Button>
                      )}
                      {isSaved && (
                        <Button
                          disabled={checkingId === draft.id}
                          onClick={() => void handleCheckAndDiscover(draft)}
                          variant="secondary"
                        >
                          {checkingId === draft.id ? "探测中…" : "探测连通"}
                        </Button>
                      )}
                      <Button
                        disabled={
                          !draft.name.trim() ||
                          (draft.transport === "STDIO" ? !draft.command.trim() : !draft.url.trim())
                        }
                        onClick={() => void handleSaveServer()}
                        variant="primary"
                      >
                        保存配置
                      </Button>
                    </div>
                  </div>
                </>
              )}

              {detailTab === "tools" && (
                <div className="flex flex-col gap-2.5">
                  <div className="flex items-center justify-between">
                    <span className="text-[12px] text-[var(--mio-text-muted)]">
                      已发现工具（{discoveredTools.length}）
                    </span>
                    {isSaved && (
                      <Button
                        disabled={checkingId === draft.id}
                        onClick={() => void handleCheckAndDiscover(draft)}
                        variant="secondary"
                      >
                        {checkingId === draft.id ? "拉取中…" : "重新探测拉取"}
                      </Button>
                    )}
                  </div>
                  {discoveredTools.length === 0 ? (
                    <EmptyState className="py-8" />
                  ) : (
                    discoveredTools.map((t) => (
                      <div
                        key={t.name}
                        className="rounded-[12px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35 px-3.5 py-2.5"
                      >
                        <div className="font-mono text-[12.5px] font-semibold text-[var(--mio-text)]">
                          {t.name}
                        </div>
                        {t.description && (
                          <div className="mt-1 text-[12px] leading-relaxed text-[var(--mio-text-muted)]">
                            {t.description}
                          </div>
                        )}
                      </div>
                    ))
                  )}
                </div>
              )}

              {detailTab === "prompts" && isSaved && (
                <McpPromptsTab server={draft} onError={setError} />
              )}

              {detailTab === "resources" && isSaved && (
                <McpResourcesTab server={draft} onError={setError} />
              )}

              {detailTab === "skills" && isSaved && (
                <McpSkillsTab server={draft} onError={setError} />
              )}

              {detailTab === "oauth" && (
                <McpOAuthPanel
                  server={draft}
                  isSaved={isSaved}
                  authorized={oauthState.authorizedServerIds.includes(draft.id)}
                  authChallenge={snapshot.serverStatuses[draft.id]?.authChallenge ?? null}
                  onError={setError}
                  onChanged={() => reload(draft.id)}
                  onGoToConfig={() => setDetailTab("config")}
                />
              )}
            </CardGroup>
          )
        }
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
          await reload(null);
        }}
      />
    </div>
  );
}

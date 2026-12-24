import { useEffect, useRef, useState } from "react";
import type { McpServer, ToolCatalogItem } from "@/api/configTypes";
import type { McpOAuthState, McpRuntimeSnapshot } from "@/api/runtimeTypes";
import {
  AppIcons,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  ListRow,
  MasterDetailLayout,
  SegmentedPill,
  showToast,
  StatusBanner,
  type SegmentedOption,
} from "@/designsystem";
import { useClientScope, validateHttpUrl } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";
import { McpPromptsTab, McpResourcesTab, McpSkillsTab } from "./McpExtrasTabs";
import { McpOAuthPanel } from "./McpOAuthPanel";
import { formatStdioArgs, McpServerConfigForm, parseStdioArgs } from "./McpServerConfigForm";
import {
  EMPTY_MCP_SNAPSHOT,
  filterMcpCachedTools,
  mcpStatusPillStyle,
  McpToolsTab,
} from "./McpToolsTab";

type McpDetailTab = "config" | "tools" | "prompts" | "resources" | "skills" | "oauth";

interface McpServersPanelProps {
  createSignal: number;
  onChanged?: () => void;
}

/**
 * 工具集合 · MCP 服务（主从双栏 + 右主区分段原位承载配置/工具清单/OAuth 2.1，零编辑弹窗）。
 */
export function McpServersPanel({ createSignal, onChanged }: McpServersPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("mcp", "mcp_runtime", "tools");
  const [servers, setServers] = useState<McpServer[]>([]);
  const [snapshot, setSnapshot] = useState<McpRuntimeSnapshot>(EMPTY_MCP_SNAPSHOT);
  const [oauthState, setOauthState] = useState<McpOAuthState>({ authorizedServerIds: [] });
  const [longTaskIds, setLongTaskIds] = useState<Set<string>>(new Set());
  const [draft, setDraft] = useState<McpServer | null>(null);
  const [argsDraft, setArgsDraft] = useState("");
  const [detailTab, setDetailTab] = useState<McpDetailTab>("config");
  const [discoveredTools, setDiscoveredTools] = useState<ToolCatalogItem[]>([]);

  const [saving, setSaving] = useState(false);
  const [checkingId, setCheckingId] = useState<string | null>(null);
  const [refreshingAll, setRefreshingAll] = useState(false);
  const [deleteTarget, setDeleteTarget] = useState<McpServer | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const lastSignalRef = useRef(createSignal);
  const prevSavedIdRef = useRef<string | null>(null);
  const scope = useClientScope(client);
  const draftRef = useRef(draft);
  draftRef.current = draft;
  const serversRef = useRef(servers);
  serversRef.current = servers;

  function selectServer(s: McpServer, snap?: McpRuntimeSnapshot) {
    scope.invalidateChannel("probe");
    setCheckingId(null);
    setDraft({ ...s });
    setArgsDraft(formatStdioArgs(s.args ?? []));
    setDetailTab("config");
    setDiscoveredTools(filterMcpCachedTools(snap ?? snapshot, s.id));
    setNotice(null);
    setError(null);
  }

  async function reload(preferId?: string | null, preserveUi = false) {
    const run = scope.beginChannel("load");
    if (!run) return;
    const [mRes, snapRes, oauthRes, settingsRes] = await Promise.allSettled([
      run.client.listMcpServers(),
      run.client.getMcpRuntimeSnapshot(),
      run.client.getMcpOAuthState(),
      run.client.getToolSettings(),
    ]);
    if (!run.isCurrent()) return;
    if (mRes.status === "rejected") {
      throw mRes.reason;
    }
    const m = mRes.value;
    const errs: string[] = [];
    const snap = snapRes.status === "fulfilled" ? snapRes.value : EMPTY_MCP_SNAPSHOT;
    if (snapRes.status === "rejected") {
      errs.push(
        `加载运行快照失败：${snapRes.reason instanceof Error ? snapRes.reason.message : String(snapRes.reason)}`,
      );
    }
    const oauth =
      oauthRes.status === "fulfilled" ? oauthRes.value : { authorizedServerIds: [] as string[] };
    if (oauthRes.status === "rejected") {
      errs.push(
        `加载 OAuth 状态失败：${oauthRes.reason instanceof Error ? oauthRes.reason.message : String(oauthRes.reason)}`,
      );
    }
    const settings = settingsRes.status === "fulfilled" ? settingsRes.value : null;
    if (settingsRes.status === "rejected") {
      errs.push(
        `加载工具设置失败：${settingsRes.reason instanceof Error ? settingsRes.reason.message : String(settingsRes.reason)}`,
      );
    }
    const curDraft = draftRef.current;
    const curServers = serversRef.current;
    setServers(m);
    setSnapshot(snap);
    setOauthState(oauth);
    setLongTaskIds(new Set(settings?.mcpLongTaskServerIds ?? []));
    if (errs.length > 0) setError(errs.join("；"));

    const targetId = preferId === undefined ? curDraft?.id : preferId;
    const matched = m.find((x) => x.id === targetId) ?? m[0] ?? null;
    if (preserveUi) {
      if (curDraft && !curServers.some((x) => x.id === curDraft.id)) return;
      if (matched && curDraft?.id === matched.id) {
        setDiscoveredTools(filterMcpCachedTools(snap, matched.id));
        return;
      }
    }
    if (matched) {
      selectServer(matched, snap);
      if (errs.length > 0) setError(errs.join("；"));
    } else {
      setDraft(null);
      setArgsDraft("");
      setDiscoveredTools([]);
    }
  }

  useEffect(() => {
    scope.invalidateChannel("load");
    scope.invalidateChannel("probe");
    prevSavedIdRef.current = null;
    setServers([]);
    setSnapshot(EMPTY_MCP_SNAPSHOT);
    setOauthState({ authorizedServerIds: [] });
    setLongTaskIds(new Set());
    setDraft(null);
    setArgsDraft("");
    setDetailTab("config");
    setDiscoveredTools([]);
    setSaving(false);
    setCheckingId(null);
    setRefreshingAll(false);
    setDeleteTarget(null);
    setNotice(null);
    setError(null);
    const run = scope.begin();
    if (!run) return;
    reload(null).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [client]);

  useEffect(() => {
    if (scopeRev === 0) return;
    const run = scope.begin();
    if (!run) return;
    reload(undefined, true).catch((e) => {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    });
  }, [scopeRev]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draftRef.current && serversRef.current.some((x) => x.id === draftRef.current?.id)) {
        prevSavedIdRef.current = draftRef.current.id;
      }
      scope.invalidateChannel("probe");
      setCheckingId(null);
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
    if (!draft || saving) return;
    const run = scope.begin();
    if (!run) return;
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
    setSaving(true);
    try {
      const payload: McpServer = {
        ...draft,
        name: draft.name.trim(),
        url: draft.transport === "STDIO" ? "" : draft.url.trim(),
        command: draft.transport === "STDIO" ? draft.command.trim() : "",
        args: draft.transport === "STDIO" ? parseStdioArgs(argsDraft) : [],
      };
      await run.client.upsertMcpServer(payload);
      if (!run.isCurrent()) return;
      let invalidateErr: string | null = null;
      try {
        await run.client.invalidateMcpServer(payload.id);
      } catch (ie) {
        invalidateErr = ie instanceof Error ? ie.message : String(ie);
      }
      if (!run.isCurrent()) return;
      await reload(payload.id);
      run.apply(() => {
        onChanged?.();
        if (invalidateErr) {
          setError(`配置已保存，但刷新服务缓存失败：${invalidateErr}`);
        } else {
          setNotice("MCP 服务配置已保存");
        }
      });
    } catch (e) {
      run.apply(() => setError(e instanceof Error ? e.message : String(e)));
    } finally {
      run.apply(() => setSaving(false));
    }
  }

  async function handleCheckAndDiscover(s: McpServer) {
    if (!client) return;
    const probeTarget: McpServer =
      s.transport === "STDIO"
        ? { ...s, command: s.command.trim(), args: parseStdioArgs(argsDraft) }
        : { ...s, url: s.url.trim() };
    if (probeTarget.transport !== "STDIO") {
      const urlErr = validateHttpUrl(probeTarget.url, "MCP 服务 URL");
      if (urlErr) {
        setError(urlErr);
        setNotice(null);
        return;
      }
    } else if (!probeTarget.command) {
      setError("请填写 STDIO 启动命令");
      setNotice(null);
      return;
    }
    const run = scope.beginChannel("probe");
    if (!run) return;
    const targetId = probeTarget.id;
    setCheckingId(targetId);
    setError(null);
    setNotice(null);
    try {
      const snap = await run.client.checkMcpServer(probeTarget);
      if (!scope.isCurrentClient(run.client)) return;
      setSnapshot(snap);
      if (!run.isCurrent() || draftRef.current?.id !== targetId) return;
      const st = snap.serverStatuses[targetId];
      const conn = snap.connectionStates[targetId] ?? "";
      if (conn.toLowerCase() === "connected") {
        const tools = await run.client.listMcpServerTools(probeTarget);
        run.apply(() => {
          if (draftRef.current?.id !== targetId) return;
          setDiscoveredTools(tools);
          setDetailTab("tools");
          onChanged?.();
          showToast(`${probeTarget.name} 已连通，发现 ${tools.length} 件工具`, "success");
        });
      } else {
        setError(st?.errorMessage || `${probeTarget.name} 探测未连通（状态：${conn || "未知"}）`);
      }
    } catch (e) {
      run.apply(() => {
        if (draftRef.current?.id !== targetId) return;
        setError(e instanceof Error ? e.message : String(e));
      });
    } finally {
      run.apply(() => setCheckingId(null));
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
                if (refreshingAll) return;
                const run = scope.begin();
                if (!run) return;
                setRefreshingAll(true);
                setError(null);
                setNotice(null);
                const enabledIds = servers.filter((s) => s.enabled).map((s) => s.id);
                void run.client
                  .refreshMcpCatalog(enabledIds)
                  .then((tools) => {
                    if (!run.isCurrent()) return;
                    onChanged?.();
                    setNotice(`已刷新全部 MCP 工具目录（共 ${tools.length} 件）`);
                    return reload(undefined, true);
                  })
                  .catch((e) => {
                    run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                  })
                  .finally(() => {
                    run.apply(() => setRefreshingAll(false));
                  });
              }}
              className="mio-tactile cursor-pointer whitespace-nowrap text-mio-xs font-medium text-[var(--mio-accent)] disabled:opacity-50"
            >
              {refreshingAll ? "刷新中…" : "刷新目录"}
            </button>
          ) : undefined
        }
        listEmpty={servers.length === 0}
        listContent={servers.map((s) => {
          const connState = snapshot.connectionStates[s.id] ?? "Idle";
          const pill = mcpStatusPillStyle(checkingId === s.id ? "checking" : connState);
          const count = snapshot.cachedToolCounts[s.id] ?? 0;
          return (
            <ListRow
              key={s.id}
              appearance="grouped"
              active={draft?.id === s.id}
              dimmed={!s.enabled}
              onClick={() => selectServer(s)}
              leading={<AppIcons.Plugin className="h-mio-icon-md w-mio-icon-md text-[var(--mio-accent)]" />}
              title={s.name}
              badge={
                <span className={`rounded-full px-1.5 py-0.5 text-mio-2xs font-medium ${pill.cls}`}>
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
                <McpServerConfigForm
                  draft={draft}
                  argsDraft={argsDraft}
                  isSaved={isSaved}
                  saving={saving}
                  checking={checkingId === draft.id}
                  longTask={longTaskIds.has(draft.id)}
                  statusError={snapshot.serverStatuses[draft.id]?.errorMessage}
                  onChangeDraft={setDraft}
                  onChangeArgs={setArgsDraft}
                  onToggleLongTask={(v) => {
                    const run = scope.begin();
                    if (!run) return;
                    const targetId = draft.id;
                    void run.client
                      .setMcpLongTask(targetId, v)
                      .then(() => {
                        run.apply(() => {
                          setLongTaskIds((prev) => {
                            const next = new Set(prev);
                            if (v) next.add(targetId);
                            else next.delete(targetId);
                            return next;
                          });
                        });
                      })
                      .catch((e) => {
                        run.apply(() => setError(e instanceof Error ? e.message : String(e)));
                      });
                  }}
                  onDelete={() => setDeleteTarget(draft)}
                  onCancelDraft={handleCancelDraft}
                  onCheckAndDiscover={() => void handleCheckAndDiscover(draft)}
                  onSave={() => void handleSaveServer()}
                />
              )}

              {detailTab === "tools" && (
                <McpToolsTab
                  tools={discoveredTools}
                  isSaved={isSaved}
                  checking={checkingId === draft.id}
                  onRediscover={() => void handleCheckAndDiscover(draft)}
                  onError={setError}
                />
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
          if (!deleteTarget) return;
          const run = scope.begin();
          if (!run) return;
          const target = deleteTarget;
          try {
            await run.client.deleteMcpServer(target.id);
          } catch (e) {
            if (!run.isCurrent()) return;
            throw e;
          }
          if (!run.isCurrent()) return;
          setDeleteTarget(null);
          setError(null);
          setNotice(`已删除 MCP 服务：${target.name}`);
          onChanged?.();
          await reload(null)
            .then(() => {
              run.apply(() => setNotice(`已删除 MCP 服务：${target.name}`));
            })
            .catch((e) => {
              run.apply(() => setError(e instanceof Error ? e.message : String(e)));
            });
        }}
      />
    </div>
  );
}

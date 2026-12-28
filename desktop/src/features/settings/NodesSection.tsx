import { useEffect, useMemo, useRef, useState } from "react";
import { useShallow } from "zustand/react/shallow";
import {
  formatSandboxBackendLabel,
  getShellCapabilities,
  splitDeclaredCapabilities,
} from "@/api/capabilities";
import { getLocalSidecarStatus, type SidecarStatus } from "@/api/localSidecar";
import type { SavedNodeProfile } from "@/api/types";
import {
  Badge,
  Button,
  CardGroup,
  ConfirmDialog,
  DetailPanelHeader,
  EntityCard,
  EntityIcon,
  FieldLabel,
  ListRow,
  MasterDetailLayout,
  StatusBanner,
  StatusDot,
  TextInput,
} from "@/designsystem";
import { validateHttpUrl } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { LOCAL_SIDECAR_NODE_ID, useNodeStore } from "@/store/nodeStore";

interface NodesSectionProps {
  onConnect: () => void;
  createSignal: number;
}

/**
 * 服务配置 · 服务器节点（主从双栏原位编辑，彻底取消编辑弹窗）：
 * 顶部紧凑展示当前节点连接态与本机 Sidecar；下方左栏为已保存节点列表，右栏原位编辑/连接/删除。
 */
export function NodesSection({ onConnect, createSignal }: NodesSectionProps) {
  const node = useNodeStore(
    useShallow((s) => ({
      nodes: s.nodes,
      activeNodeId: s.activeNodeId,
      status: s.status,
      serverInfo: s.serverInfo,
      sidecarInfo: s.sidecarInfo,
      error: s.error,
      setError: s.setError,
      selectNode: s.selectNode,
      upsertNode: s.upsertNode,
      removeNode: s.removeNode,
      disconnect: s.disconnect,
      stopLocalSidecar: s.stopLocalSidecar,
    })),
  );
  const { workspaceCount, sessionCount } = useChatStore(
    useShallow((s) => ({
      workspaceCount: s.workspaces.length,
      sessionCount: s.sessions.length,
    })),
  );

  const [draft, setDraft] = useState<SavedNodeProfile | null>(() => {
    const active = node.nodes.find((n) => n.id === node.activeNodeId) ?? node.nodes[0];
    return active ? { ...active } : null;
  });
  const [deleteTarget, setDeleteTarget] = useState<SavedNodeProfile | null>(null);
  const [sidecarStatus, setSidecarStatus] = useState<SidecarStatus | null>(null);
  const [stoppingSidecar, setStoppingSidecar] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [urlError, setUrlError] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const prevSavedNodeIdRef = useRef<string | null>(null);
  const mountedRef = useRef(true);
  const shellCaps = useMemo(() => getShellCapabilities(), []);
  const nodeCaps = useMemo(() => splitDeclaredCapabilities(node.serverInfo), [node.serverInfo]);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    if (!shellCaps.sidecarSupported) return;
    let cancelled = false;
    void getLocalSidecarStatus()
      .then((st) => {
        if (!cancelled) setSidecarStatus(st);
      })
      .catch((err) => {
        if (!cancelled) {
          console.warn("[NodesSection] getLocalSidecarStatus failed:", err);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [shellCaps.sidecarSupported, node.status, node.sidecarInfo]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      if (draft && node.nodes.some((n) => n.id === draft.id)) {
        prevSavedNodeIdRef.current = draft.id;
      }
      setNotice(null);
      setFormError(null);
      setUrlError(null);
      setDraft({
        id: `node-${Date.now()}`,
        name: `节点 ${node.nodes.length + 1}`,
        baseUrl: "http://127.0.0.1:8765",
        token: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, node.nodes.length]);

  useEffect(() => {
    if (draft && !node.nodes.some((n) => n.id === draft.id)) return;
    if (!draft && node.nodes.length > 0) {
      const preferred = node.nodes.find((n) => n.id === node.activeNodeId) ?? node.nodes[0];
      if (preferred) setDraft({ ...preferred });
    }
  }, [node.nodes, node.activeNodeId, draft]);

  const isSavedNode = Boolean(draft && node.nodes.some((n) => n.id === draft.id));
  const isDraftConnected = Boolean(
    draft && draft.id === node.activeNodeId && node.status === "connected",
  );

  function handleCancelDraft() {
    setFormError(null);
    setUrlError(null);
    setNotice(null);
    const prev =
      (prevSavedNodeIdRef.current && node.nodes.find((n) => n.id === prevSavedNodeIdRef.current)) ||
      node.nodes.find((n) => n.id === node.activeNodeId) ||
      node.nodes[0] ||
      null;
    setDraft(prev ? { ...prev } : null);
  }

  function handleSave(andConnect: boolean) {
    if (!draft) return;
    const err = validateHttpUrl(draft.baseUrl, "服务地址");
    if (err) {
      setUrlError(err);
      setFormError(err);
      setNotice(null);
      return;
    }
    setUrlError(null);
    setFormError(null);
    node.setError(null);
    const saved: SavedNodeProfile = {
      id: draft.id,
      name: draft.name.trim() || "未命名节点",
      baseUrl: draft.baseUrl.trim(),
      token: draft.token.trim(),
    };
    node.upsertNode(saved);
    setDraft(saved);
    if (andConnect || node.status !== "connected") {
      node.selectNode(saved.id);
    }
    setNotice(andConnect ? "正在连接所选节点…" : "节点配置已保存");
    if (andConnect) onConnect();
  }

  async function handleStopLocalSidecar() {
    if (stoppingSidecar) return;
    setStoppingSidecar(true);
    setFormError(null);
    node.setError(null);
    setNotice(null);
    try {
      await node.stopLocalSidecar();
      const st = await getLocalSidecarStatus();
      if (mountedRef.current) {
        setSidecarStatus(st);
        setNotice("内置内核已停止");
      }
    } catch (e) {
      if (mountedRef.current) {
        setFormError(`停止内置内核失败：${e instanceof Error ? e.message : String(e)}`);
      }
    } finally {
      if (mountedRef.current) setStoppingSidecar(false);
    }
  }

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <StatusDot
              size="md"
              tone={
                node.status === "connected"
                  ? "success"
                  : node.status === "error"
                    ? "danger"
                    : "muted"
              }
            />
            <div>
              <div className="text-mio-base font-semibold text-[var(--mio-text)]">
                {node.serverInfo?.name ||
                  (node.status === "connecting"
                    ? "连接中…"
                    : node.status === "connected"
                      ? "已连接"
                      : "未连接节点")}
              </div>
              {node.serverInfo && (
                <div className="text-mio-xs text-[var(--mio-text-muted)]">
                  {node.serverInfo.platform} · {node.serverInfo.runtimeMode} · v
                  {node.serverInfo.protocolVersion} · {workspaceCount} 工作区 /{" "}
                  {sessionCount} 会话
                </div>
              )}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {shellCaps.sidecarSupported && sidecarStatus?.running && (
              <Button
                disabled={stoppingSidecar}
                onClick={() => void handleStopLocalSidecar()}
                variant="secondary"
              >
                {stoppingSidecar ? "停止中…" : "停止内置内核"}
              </Button>
            )}
            {shellCaps.sidecarSupported && (
              <Button
                disabled={!sidecarStatus?.available || node.status === "connecting"}
                onClick={() => {
                  node.selectNode(LOCAL_SIDECAR_NODE_ID);
                  onConnect();
                }}
                variant="primary"
              >
                {node.activeNodeId === LOCAL_SIDECAR_NODE_ID && node.status === "connected"
                  ? "重连内置内核"
                  : "连接内置内核"}
              </Button>
            )}
            {node.status === "connected" && (
              <Button onClick={() => node.disconnect()} variant="secondary">
                断开连接
              </Button>
            )}
          </div>
        </div>

        {node.status === "connected" &&
          (nodeCaps.core.length > 0 || nodeCaps.platform.length > 0) && (
            <div className="flex flex-col gap-1.5 border-t-mio-hairline border-[var(--mio-border)]/60 pt-2.5">
              <div className="text-mio-xs font-medium text-[var(--mio-text-muted)]">
                当前节点能力（{nodeCaps.core.length + nodeCaps.platform.length}）
              </div>
              <div className="flex flex-wrap gap-1.5">
                {node.serverInfo?.sandboxBackend && (
                  <Badge
                    tone={node.serverInfo.sandboxReady ? "success" : "warning"}
                    size="sm"
                    title={`sandboxBackend=${node.serverInfo.sandboxBackend}`}
                  >
                    OS 沙箱：{formatSandboxBackendLabel(node.serverInfo.sandboxBackend)} ·{" "}
                    {node.serverInfo.sandboxReady ? "就绪" : "未就绪"}
                  </Badge>
                )}
                {nodeCaps.platform.map((cap) => (
                  <Badge key={cap.id} title={cap.id} tone="accent" size="sm">
                    {cap.label}
                  </Badge>
                ))}
                {nodeCaps.core.map((cap) => (
                  <Badge key={cap.id} title={cap.id} tone="neutral" size="sm">
                    {cap.label}
                  </Badge>
                ))}
              </div>
            </div>
          )}

        <div className="flex flex-wrap items-center justify-between gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-2 text-mio-xs text-[var(--mio-text-muted)]">
          <span>
            本机壳子：{shellCaps.isTauri ? `Tauri 2 (${shellCaps.os})` : "浏览器调试壳"}
          </span>
          <div className="flex flex-wrap gap-1.5">
            <Badge>
              悬浮伙伴：{shellCaps.desktopPetOverlay ? "原生置顶" : "应用内"}
            </Badge>
            <Badge>
              内置内核：
              {sidecarStatus?.running
                ? `运行中 :${sidecarStatus.info?.port ?? ""}`
                : shellCaps.sidecarSupported && sidecarStatus?.available
                  ? "就绪"
                  : "仅桌面壳"}
            </Badge>
          </div>
        </div>
      </EntityCard>

      <StatusBanner
        error={formError ?? node.error}
        notice={notice}
        onDismiss={() => {
          setFormError(null);
          node.setError(null);
          setNotice(null);
        }}
      />

      <MasterDetailLayout
        listTitle={`已保存节点（${node.nodes.length}）`}
        emptyIcon="Server"
        listEmpty={node.nodes.length === 0}
        listContent={node.nodes.map((item) => {
          const selected = draft?.id === item.id;
          const live = item.id === node.activeNodeId && node.status === "connected";
          return (
            <ListRow
              key={item.id}
              appearance="grouped"
              active={selected}
              onClick={() => {
                setNotice(null);
                setFormError(null);
                setUrlError(null);
                setDraft({ ...item });
              }}
              leading={<EntityIcon name={item.name} size={32} accent={live} />}
              title={item.name}
              badge={live ? <Badge tone="accent">已连</Badge> : undefined}
              subtitle={<span className="font-mono">{item.baseUrl}</span>}
            />
          );
        })}
        detailContent={
          !draft ? null : (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={<EntityIcon name={draft.name || "节点"} size={36} accent={isDraftConnected} />}
                title={draft.name.trim() || "新建服务器节点"}
                subtitle={<span className="font-mono">{draft.baseUrl || "未填写地址"}</span>}
                actions={
                  isSavedNode && node.nodes.length > 1 ? (
                    <Button
                      onClick={() => setDeleteTarget(draft)}
                      variant="danger"
                    >
                      删除节点
                    </Button>
                  ) : undefined
                }
              />

              <FieldLabel label="节点名称">
                <TextInput
                  value={draft.name}
                  onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                />
              </FieldLabel>

              <FieldLabel label="服务地址" error={urlError}>
                <TextInput
                  value={draft.baseUrl}
                  invalid={Boolean(urlError)}
                  onChange={(e) => {
                    setDraft({ ...draft, baseUrl: e.target.value });
                    if (urlError) setUrlError(null);
                    if (formError) setFormError(null);
                  }}
                  placeholder="http://127.0.0.1:8765"
                  mono
                />
              </FieldLabel>

              <FieldLabel label="Bearer Token">
                <TextInput
                  type="password"
                  value={draft.token}
                  onChange={(e) => setDraft({ ...draft, token: e.target.value })}
                  placeholder="留空表示无鉴权"
                  mono
                />
              </FieldLabel>

              <div className="flex flex-wrap justify-end gap-2 border-t-mio-hairline border-[var(--mio-border)]/60 pt-3">
                {!isSavedNode && (
                  <Button onClick={handleCancelDraft} variant="secondary">
                    取消
                  </Button>
                )}
                <Button onClick={() => handleSave(false)} variant="secondary">
                  仅保存
                </Button>
                <Button
                  disabled={node.status === "connecting" || !draft.baseUrl.trim()}
                  onClick={() => handleSave(true)}
                  variant="primary"
                >
                  {isDraftConnected ? "保存并重连" : "保存并连接"}
                </Button>
              </div>
            </CardGroup>
          )
        }
      />

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除服务器节点？"
        description={
          deleteTarget
            ? `确定从本机列表中移除节点「${deleteTarget.name}」（${deleteTarget.baseUrl}）？`
            : undefined
        }
        confirmLabel="删除"
        danger
        onClose={() => setDeleteTarget(null)}
        onConfirm={() => {
          if (!deleteTarget) return;
          const deletedId = deleteTarget.id;
          node.removeNode(deletedId);
          setDeleteTarget(null);
          if (draft?.id === deletedId) setDraft(null);
        }}
      />
    </div>
  );
}

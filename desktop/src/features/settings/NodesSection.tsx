import { useEffect, useMemo, useRef, useState } from "react";
import { getShellCapabilities, splitDeclaredCapabilities } from "@/api/capabilities";
import { getLocalSidecarStatus, type SidecarStatus } from "@/api/localSidecar";
import type { SavedNodeProfile } from "@/api/types";
import {
  CardGroup,
  ConfirmDialog,
  DANGER_BTN_CLS,
  DetailPanelHeader,
  EmptyState,
  EntityCard,
  EntityIcon,
  FIELD_CLS,
  FieldLabel,
  GHOST_BTN_CLS,
  ListRow,
  MasterDetailLayout,
  PRIMARY_BTN_CLS,
  StatusBanner,
} from "@/designsystem";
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
  const node = useNodeStore();
  const chat = useChatStore();

  const [draft, setDraft] = useState<SavedNodeProfile | null>(() => {
    const active = node.nodes.find((n) => n.id === node.activeNodeId) ?? node.nodes[0];
    return active ? { ...active } : null;
  });
  const [deleteTarget, setDeleteTarget] = useState<SavedNodeProfile | null>(null);
  const [sidecarStatus, setSidecarStatus] = useState<SidecarStatus | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const lastSignalRef = useRef(createSignal);
  const shellCaps = useMemo(() => getShellCapabilities(), []);
  const nodeCaps = useMemo(() => splitDeclaredCapabilities(node.serverInfo), [node.serverInfo]);

  useEffect(() => {
    if (!shellCaps.sidecarSupported) return;
    void getLocalSidecarStatus()
      .then(setSidecarStatus)
      .catch(() => {});
  }, [shellCaps.sidecarSupported, node.status, node.sidecarInfo]);

  useEffect(() => {
    if (createSignal > lastSignalRef.current) {
      setNotice(null);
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

  function handleSave(andConnect: boolean) {
    if (!draft) return;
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

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <span
              className={`h-2.5 w-2.5 rounded-full ${
                node.status === "connected"
                  ? "bg-[var(--mio-success)]"
                  : node.status === "error"
                    ? "bg-[var(--mio-danger)]"
                    : "bg-[var(--mio-outline)]"
              }`}
            />
            <div>
              <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                {node.serverInfo?.name ||
                  (node.status === "connecting"
                    ? "连接中…"
                    : node.status === "connected"
                      ? "已连接"
                      : "未连接节点")}
              </div>
              {node.serverInfo && (
                <div className="text-[11.5px] text-[var(--mio-text-muted)]">
                  {node.serverInfo.platform} · {node.serverInfo.runtimeMode} · v
                  {node.serverInfo.protocolVersion} · {chat.workspaces.length} 工作区 /{" "}
                  {chat.sessions.length} 会话
                </div>
              )}
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            {shellCaps.sidecarSupported && sidecarStatus?.running && (
              <button
                type="button"
                onClick={() =>
                  void node
                    .stopLocalSidecar()
                    .then(() => getLocalSidecarStatus().then(setSidecarStatus))
                }
                className={GHOST_BTN_CLS}
              >
                停止内置内核
              </button>
            )}
            {shellCaps.sidecarSupported && (
              <button
                type="button"
                disabled={!sidecarStatus?.available || node.status === "connecting"}
                onClick={() => {
                  node.selectNode(LOCAL_SIDECAR_NODE_ID);
                  onConnect();
                }}
                className={PRIMARY_BTN_CLS}
              >
                {node.activeNodeId === LOCAL_SIDECAR_NODE_ID && node.status === "connected"
                  ? "重连内置内核"
                  : "连接内置内核"}
              </button>
            )}
            {node.status === "connected" && (
              <button type="button" onClick={() => node.disconnect()} className={GHOST_BTN_CLS}>
                断开连接
              </button>
            )}
          </div>
        </div>

        {node.status === "connected" &&
          (nodeCaps.core.length > 0 || nodeCaps.platform.length > 0) && (
            <div className="flex flex-col gap-1.5 border-t border-[var(--mio-border)]/60 pt-2.5">
              <div className="text-[11px] font-medium text-[var(--mio-text-muted)]">
                当前节点能力（{nodeCaps.core.length + nodeCaps.platform.length}）
              </div>
              <div className="flex flex-wrap gap-1.5">
                {nodeCaps.platform.map((cap) => (
                  <span
                    key={cap.id}
                    title={cap.id}
                    className="rounded-full bg-[var(--mio-accent-soft)]/70 px-2.5 py-0.5 text-[11px] font-medium text-[var(--mio-accent-soft-fg)]"
                  >
                    {cap.label}
                  </span>
                ))}
                {nodeCaps.core.map((cap) => (
                  <span
                    key={cap.id}
                    title={cap.id}
                    className="rounded-full bg-[var(--mio-surface-container)] px-2.5 py-0.5 text-[11px] text-[var(--mio-text-muted)]"
                  >
                    {cap.label}
                  </span>
                ))}
              </div>
            </div>
          )}

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-2 text-[11.5px] text-[var(--mio-text-muted)]">
          <span>
            本机壳子：{shellCaps.isTauri ? `Tauri 2 (${shellCaps.os})` : "浏览器调试壳"}
          </span>
          <div className="flex flex-wrap gap-1.5">
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px]">
              悬浮伙伴：{shellCaps.desktopPetOverlay ? "原生置顶" : "应用内"}
            </span>
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px]">
              内置内核：
              {sidecarStatus?.running
                ? `运行中 :${sidecarStatus.info?.port ?? ""}`
                : shellCaps.sidecarSupported && sidecarStatus?.available
                  ? "就绪"
                  : "仅桌面壳"}
            </span>
          </div>
        </div>
      </EntityCard>

      <StatusBanner error={node.error} notice={notice} />

      <MasterDetailLayout
        listTitle={`已保存节点（${node.nodes.length}）`}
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
                setDraft({ ...item });
              }}
              leading={<EntityIcon name={item.name} size={32} accent={live} />}
              title={item.name}
              badge={
                live ? (
                  <span className="rounded-full bg-[var(--mio-accent-soft)]/70 px-1.5 py-0.5 text-[10px] font-medium text-[var(--mio-accent-soft-fg)]">
                    已连
                  </span>
                ) : undefined
              }
              subtitle={<span className="font-mono">{item.baseUrl}</span>}
            />
          );
        })}
        detailContent={
          !draft ? (
            <CardGroup title="节点配置">
              <EmptyState className="py-10" />
            </CardGroup>
          ) : (
            <CardGroup bodyClassName="flex flex-col gap-4">
              <DetailPanelHeader
                leading={<EntityIcon name={draft.name || "节点"} size={36} accent={isDraftConnected} />}
                title={draft.name.trim() || "新建服务器节点"}
                subtitle={<span className="font-mono">{draft.baseUrl || "未填写地址"}</span>}
                actions={
                  isSavedNode && node.nodes.length > 1 ? (
                    <button
                      type="button"
                      onClick={() => setDeleteTarget(draft)}
                      className={DANGER_BTN_CLS}
                    >
                      删除节点
                    </button>
                  ) : undefined
                }
              />

              <FieldLabel label="节点名称">
                <input
                  value={draft.name}
                  onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                  className={FIELD_CLS}
                />
              </FieldLabel>

              <FieldLabel label="服务地址">
                <input
                  value={draft.baseUrl}
                  onChange={(e) => setDraft({ ...draft, baseUrl: e.target.value })}
                  placeholder="http://127.0.0.1:8765"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              <FieldLabel label="Bearer Token">
                <input
                  type="password"
                  value={draft.token}
                  onChange={(e) => setDraft({ ...draft, token: e.target.value })}
                  placeholder="留空表示无鉴权"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>

              <div className="flex flex-wrap justify-end gap-2 border-t border-[var(--mio-border)]/60 pt-3">
                <button type="button" onClick={() => handleSave(false)} className={GHOST_BTN_CLS}>
                  仅保存
                </button>
                <button
                  type="button"
                  disabled={node.status === "connecting" || !draft.baseUrl.trim()}
                  onClick={() => handleSave(true)}
                  className={PRIMARY_BTN_CLS}
                >
                  {isDraftConnected ? "保存并重连" : "保存并连接"}
                </button>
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

import { useEffect, useMemo, useRef, useState } from "react";
import { getShellCapabilities, splitDeclaredCapabilities } from "@/api/capabilities";
import { getLocalSidecarStatus, type SidecarStatus } from "@/api/localSidecar";
import type { SavedNodeProfile } from "@/api/types";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { LOCAL_SIDECAR_NODE_ID, useNodeStore } from "@/store/nodeStore";
import { FIELD_CLS, FieldLabel, GHOST_BTN_CLS, PRIMARY_BTN_CLS } from "./SocketGuard";

interface NodesSectionProps {
  onConnect: () => void;
  createSignal: number;
}

/**
 * 设置分区：服务器节点（顶部当前连接态 + 清爽节点列表 + 右上角 `+` 弹窗新建 + 点击卡片弹窗编辑连接）。
 */
export function NodesSection({ onConnect, createSignal }: NodesSectionProps) {
  const node = useNodeStore();
  const chat = useChatStore();

  const [editing, setEditing] = useState<SavedNodeProfile | null>(null);
  const [sidecarStatus, setSidecarStatus] = useState<SidecarStatus | null>(null);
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
      setEditing({
        id: `node-${Date.now()}`,
        name: `节点 ${node.nodes.length + 1}`,
        baseUrl: "http://127.0.0.1:8765",
        token: "",
      });
    }
    lastSignalRef.current = createSignal;
  }, [createSignal, node.nodes.length]);

  function handleSave(andConnect: boolean) {
    if (!editing) return;
    const saved: SavedNodeProfile = {
      id: editing.id,
      name: editing.name.trim() || "未命名节点",
      baseUrl: editing.baseUrl.trim(),
      token: editing.token.trim(),
    };
    node.upsertNode(saved);
    node.selectNode(saved.id);
    setEditing(null);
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

          {node.status === "connected" && (
            <button type="button" onClick={() => node.disconnect()} className={GHOST_BTN_CLS}>
              断开连接
            </button>
          )}
        </div>

        {/* 双能力表直观呈现：远端节点能力（/api/v1/info）与本机桌面壳能力严格分表 */}
        {node.status === "connected" && (nodeCaps.core.length > 0 || nodeCaps.platform.length > 0) && (
          <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/60 pt-2.5">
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

        <div className="flex flex-wrap items-center justify-between gap-2 border-t border-[var(--mio-border)]/60 pt-2.5 text-[11.5px] text-[var(--mio-text-muted)]">
          <span>
            本机壳子：{shellCaps.isTauri ? `Tauri 2 (${shellCaps.os})` : "浏览器调试壳"}
          </span>
          <div className="flex flex-wrap gap-1.5">
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px]">
              悬浮伙伴：{shellCaps.desktopPetOverlay ? "原生置顶" : "应用内"}
            </span>
            <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px]">
              本地 Sidecar：{shellCaps.sidecarSupported ? "就绪" : "仅桌面壳"}
            </span>
          </div>
        </div>
      </EntityCard>

      {node.error && (
        <div className="rounded-[12px] border border-[var(--mio-danger)]/25 bg-[var(--mio-danger-soft)] px-3.5 py-2 text-[12px] text-[var(--mio-danger)]">
          {node.error}
        </div>
      )}

      {shellCaps.sidecarSupported && (
        <EntityCard className="flex flex-wrap items-center justify-between gap-3">
          <div className="min-w-0 flex-1">
            <div className="flex items-center gap-2">
              <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">
                本机内置 Rust 内核（Sidecar）
              </span>
              <span className="rounded-full bg-[var(--mio-surface-container)] px-2 py-0.5 text-[10.5px] text-[var(--mio-text-muted)]">
                {sidecarStatus?.running
                  ? `运行中 :${sidecarStatus.info?.port ?? ""}`
                  : sidecarStatus?.available
                    ? "已就绪"
                    : "未检测到可执行文件"}
              </span>
            </div>
            <div className="mt-0.5 truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
              {sidecarStatus?.binaryPath ||
                "将 mio-server-rs.exe 置于 desktop/src-tauri/binaries/ 或 core-rs/target/release/ 即自动识别"}
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-2">
            {sidecarStatus?.running && (
              <button
                type="button"
                onClick={() => void node.stopLocalSidecar().then(() => getLocalSidecarStatus().then(setSidecarStatus))}
                className={GHOST_BTN_CLS}
              >
                停止内核
              </button>
            )}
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
                ? "重新连接"
                : "启动并连接"}
            </button>
          </div>
        </EntityCard>
      )}

      <EntityCard className="flex flex-col gap-2.5">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
          已保存节点（{node.nodes.length}）
        </div>

        <div className="flex flex-col gap-2">
          {node.nodes.map((item) => {
            const active = item.id === node.activeNodeId;
            return (
              <div
                key={item.id}
                onClick={() => setEditing({ ...item })}
                className={`mio-tactile flex cursor-pointer items-center justify-between gap-3 rounded-[13px] border px-3.5 py-3 ${
                  active
                    ? "border-[var(--mio-accent)]/65 bg-[var(--mio-accent-soft)]/40"
                    : "border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/35"
                }`}
              >
                <div className="flex min-w-0 items-center gap-3">
                  <AppIcons.Server className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
                  <div className="min-w-0">
                    <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                      {item.name}
                    </div>
                    <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                      {item.baseUrl}
                    </div>
                  </div>
                </div>

                <div className="flex shrink-0 items-center gap-1.5" onClick={(e) => e.stopPropagation()}>
                  <button
                    type="button"
                    disabled={node.status === "connecting"}
                    onClick={() => {
                      node.selectNode(item.id);
                      onConnect();
                    }}
                    className={GHOST_BTN_CLS}
                  >
                    {active && node.status === "connected" ? "重连" : "连接"}
                  </button>
                  {node.nodes.length > 1 && (
                    <IconButton
                      label="删除节点"
                      size="sm"
                      danger
                      onClick={() => node.removeNode(item.id)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </EntityCard>

      <ModalDialog open={editing !== null} onClose={() => setEditing(null)} maxWidthClass="max-w-[440px]">
        {editing && (
          <>
            <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 pl-5 pr-3">
              <span className="text-[15px] font-semibold text-[var(--mio-text)]">
                {node.nodes.some((n) => n.id === editing.id) ? "编辑节点" : "新建服务器节点"}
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
              <FieldLabel label="服务地址">
                <input
                  value={editing.baseUrl}
                  onChange={(e) => setEditing({ ...editing, baseUrl: e.target.value })}
                  placeholder="http://127.0.0.1:8765"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
              <FieldLabel label="Bearer Token">
                <input
                  type="password"
                  value={editing.token}
                  onChange={(e) => setEditing({ ...editing, token: e.target.value })}
                  placeholder="留空表示无鉴权"
                  className={`${FIELD_CLS} font-mono`}
                />
              </FieldLabel>
              <div className="flex justify-end gap-2 pt-1">
                <button type="button" onClick={() => handleSave(false)} className={GHOST_BTN_CLS}>
                  仅保存
                </button>
                <button type="button" onClick={() => handleSave(true)} className={PRIMARY_BTN_CLS}>
                  保存并连接
                </button>
              </div>
            </div>
          </>
        )}
      </ModalDialog>
    </div>
  );
}

import { useEffect, useState } from "react";
import type { SavedNodeProfile, ServerInfoResponse } from "@/api/types";
import type { ConnectionStatus } from "@/store/nodeStore";
import { IconButton } from "@/designsystem/components/IconButton";
import { ResizeHandle } from "@/designsystem/components/ResizeHandle";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useLayoutStore } from "@/store/layoutStore";

interface InspectorDrawerProps {
  nodes: SavedNodeProfile[];
  activeNodeId: string;
  previewMode: boolean;
  status: ConnectionStatus;
  error: string | null;
  serverInfo: ServerInfoResponse | null;
  lastHeartbeatMs: number | null;
  providerCount: number;
  modelCount: number;
  sessionCount: number;
  onSelectNode: (id: string) => void;
  onUpsertNode: (profile: SavedNodeProfile) => void;
  onRemoveNode: (id: string) => void;
  onConnect: () => void;
  onEnablePreview: () => void;
  onClose: () => void;
}

export function InspectorDrawer({
  nodes,
  activeNodeId,
  previewMode,
  status,
  error,
  serverInfo,
  lastHeartbeatMs,
  providerCount,
  modelCount,
  sessionCount,
  onSelectNode,
  onUpsertNode,
  onRemoveNode,
  onConnect,
  onEnablePreview,
  onClose,
}: InspectorDrawerProps) {
  const current = nodes.find((n) => n.id === activeNodeId) ?? nodes[0];
  const inspectorWidth = useLayoutStore((s) => s.inspectorWidth);
  const setInspectorWidth = useLayoutStore((s) => s.setInspectorWidth);
  const resetInspectorWidth = useLayoutStore((s) => s.resetInspectorWidth);
  const [name, setName] = useState(current?.name ?? "本机服务");
  const [baseUrl, setBaseUrl] = useState(current?.baseUrl ?? "http://127.0.0.1:8765");
  const [token, setToken] = useState(current?.token ?? "");

  useEffect(() => {
    if (!current) return;
    setName(current.name);
    setBaseUrl(current.baseUrl);
    setToken(current.token);
  }, [current]);

  function handleSaveAndConnect() {
    if (!current) return;
    onUpsertNode({
      id: current.id,
      name: name.trim() || "未命名节点",
      baseUrl: baseUrl.trim(),
      token: token.trim(),
    });
    onConnect();
  }

  function handleAddNode() {
    const id = `node-${Date.now()}`;
    const created: SavedNodeProfile = {
      id,
      name: `节点 ${nodes.length + 1}`,
      baseUrl: "http://127.0.0.1:8765",
      token: "",
    };
    onUpsertNode(created);
    onSelectNode(id);
  }

  return (
    <aside
      style={{ width: `${inspectorWidth}px` }}
      className="relative flex h-full shrink-0 select-none flex-col border-l border-[var(--mio-border)] bg-[var(--mio-surface)]"
    >
      <ResizeHandle
        side="left"
        onResize={(dx) => setInspectorWidth(useLayoutStore.getState().inspectorWidth - dx)}
        onReset={resetInspectorWidth}
      />
      <div className="flex h-12 items-center justify-between border-b border-[var(--mio-border)] px-4">
        <span className="flex items-center gap-2 text-[13.5px] font-semibold">
          <AppIcons.Server className="h-[18px] w-[18px] text-[var(--mio-accent)]" />
          <span>节点与状态</span>
        </span>
        <IconButton label="收起右侧栏" size="sm" onClick={onClose}>
          <AppIcons.Close className="h-[18px] w-[18px]" />
        </IconButton>
      </div>

      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-4">
        <section className="flex flex-col gap-2">
          <div className="flex items-center justify-between text-[12px] font-medium text-[var(--mio-text-muted)]">
            <span>已保存节点</span>
            <button
              type="button"
              onClick={handleAddNode}
              className="inline-flex cursor-pointer items-center gap-1 text-[12px] text-[var(--mio-accent)] hover:underline"
            >
              <AppIcons.Add className="h-4 w-4" />
              <span>新增</span>
            </button>
          </div>
          <div className="flex flex-col gap-1">
            {nodes.map((n) => (
              <div
                key={n.id}
                onClick={() => onSelectNode(n.id)}
                className={`flex cursor-pointer items-center justify-between rounded-[var(--mio-radius-sm)] border px-2.5 py-2 text-[12.5px] transition-colors ${
                  !previewMode && n.id === activeNodeId
                    ? "border-[var(--mio-accent)] bg-[var(--mio-accent-soft)] text-[var(--mio-accent)]"
                    : "border-[var(--mio-border)] bg-[var(--mio-bg)] text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <span className="truncate font-medium">{n.name}</span>
                {nodes.length > 1 && (
                  <IconButton
                    label="删除节点"
                    size="sm"
                    danger
                    onClick={(e) => {
                      e.stopPropagation();
                      onRemoveNode(n.id);
                    }}
                  >
                    <AppIcons.Delete className="h-3 w-3" />
                  </IconButton>
                )}
              </div>
            ))}
          </div>
        </section>

        <section className="flex flex-col gap-2.5 rounded-[var(--mio-radius-md)] border border-[var(--mio-border)] bg-[var(--mio-bg)] p-3">
          <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
            <span>名称</span>
            <input
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 text-[13px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
          </label>
          <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
            <span>服务地址（JVM 或 Rust 服务端）</span>
            <input
              value={baseUrl}
              onChange={(e) => setBaseUrl(e.target.value)}
              placeholder="http://127.0.0.1:8765"
              className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 font-mono text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
          </label>
          <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
            <span>Bearer Token</span>
            <input
              type="password"
              value={token}
              onChange={(e) => setToken(e.target.value)}
              placeholder="server.json 中的 token"
              className="rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 font-mono text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
          </label>

          <div className="flex gap-2 pt-1">
            <button
              type="button"
              disabled={status === "connecting"}
              onClick={handleSaveAndConnect}
              className="inline-flex h-8 flex-1 cursor-pointer items-center justify-center gap-1.5 rounded-[var(--mio-radius-sm)] bg-[var(--mio-accent)] px-3 text-[12.5px] font-medium text-[var(--mio-accent-fg)] hover:opacity-90 disabled:opacity-50"
            >
              <AppIcons.Online className="h-3.5 w-3.5" />
              <span>{status === "connecting" ? "连接中…" : "保存并连接"}</span>
            </button>
            <button
              type="button"
              onClick={onEnablePreview}
              className="inline-flex h-8 cursor-pointer items-center justify-center gap-1 rounded-[var(--mio-radius-sm)] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 text-[12px] text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
              title="不连后端，使用本地离线预览验证 UI 与流式渲染"
            >
              <AppIcons.Preview className="h-3.5 w-3.5" />
              <span>离线预览</span>
            </button>
          </div>
          {error && (
            <div className="break-words rounded-[6px] bg-[var(--mio-danger-soft)] px-2.5 py-1.5 text-[12px] text-[var(--mio-danger)]">
              {error}
            </div>
          )}
        </section>

        {serverInfo && (
          <section className="flex flex-col gap-1.5 rounded-[var(--mio-radius-md)] border border-[var(--mio-border)] bg-[var(--mio-bg)] p-3 text-[12px]">
            <div className="mb-1 font-medium text-[var(--mio-text)]">当前连接信息</div>
            <InfoRow label="节点" value={serverInfo.name} />
            <InfoRow
              label="运行核"
              value={`${serverInfo.runtimeMode} · v${serverInfo.protocolVersion}`}
            />
            <InfoRow label="平台" value={`${serverInfo.osName} / ${serverInfo.arch}`} />
            <InfoRow label="服务商 / 模型" value={`${providerCount} / ${modelCount}`} />
            <InfoRow label="主会话" value={`${sessionCount}`} />
            <InfoRow
              label="SSE 心跳"
              value={lastHeartbeatMs ? new Date(lastHeartbeatMs).toLocaleTimeString() : "等待中"}
            />
          </section>
        )}
      </div>
    </aside>
  );
}

function InfoRow({ label, value }: { label: string; value: string }) {
  return (
    <div className="flex items-center justify-between gap-2">
      <span className="text-[var(--mio-text-muted)]">{label}</span>
      <span className="truncate font-mono text-[11.5px] text-[var(--mio-text)]">{value}</span>
    </div>
  );
}

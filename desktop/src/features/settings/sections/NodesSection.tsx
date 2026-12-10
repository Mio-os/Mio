import { useEffect, useState } from "react";
import { EntityCard } from "@/designsystem/components/EntityCard";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface NodesSectionProps {
  onConnect: () => void;
  onEnablePreview: () => void;
}

/**
 * 设置分区：节点与连接（实装，直连 `nodeStore`，支持多节点切换、JVM/Rust 服务连接与离线预览）。
 */
export function NodesSection({ onConnect, onEnablePreview }: NodesSectionProps) {
  const node = useNodeStore();
  const chat = useChatStore();

  const activeProfile = node.nodes.find((n) => n.id === node.activeNodeId) ?? node.nodes[0];
  const [name, setName] = useState(activeProfile?.name ?? "");
  const [baseUrl, setBaseUrl] = useState(activeProfile?.baseUrl ?? "");
  const [token, setToken] = useState(activeProfile?.token ?? "");

  useEffect(() => {
    if (!activeProfile) return;
    setName(activeProfile.name);
    setBaseUrl(activeProfile.baseUrl);
    setToken(activeProfile.token);
  }, [activeProfile?.id, activeProfile?.name, activeProfile?.baseUrl, activeProfile?.token]);

  function handleSaveAndConnect() {
    if (!activeProfile) return;
    node.upsertNode({
      id: activeProfile.id,
      name: name.trim() || "未命名节点",
      baseUrl: baseUrl.trim(),
      token: token.trim(),
    });
    onConnect();
  }

  function handleAddNode() {
    const id = `node-${Date.now()}`;
    node.upsertNode({
      id,
      name: `节点 ${node.nodes.length + 1}`,
      baseUrl: "http://127.0.0.1:8765",
      token: "",
    });
    node.selectNode(id);
  }

  return (
    <div className="flex flex-col gap-4">
      <EntityCard className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2.5">
          <span
            className={`h-2.5 w-2.5 rounded-full ${
              node.previewMode
                ? "bg-[var(--mio-accent)]"
                : node.status === "connected"
                  ? "bg-[var(--mio-success)]"
                  : node.status === "error"
                    ? "bg-[var(--mio-danger)]"
                    : "bg-[var(--mio-outline)]"
            }`}
          />
          <div>
            <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">
              {node.previewMode
                ? "离线预览模式"
                : node.serverInfo?.name || (node.status === "connected" ? "已连接" : "未连接节点")}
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

        <button
          type="button"
          onClick={onEnablePreview}
          className="mio-tactile inline-flex h-8 cursor-pointer items-center gap-1.5 rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)] px-3 text-[12px] font-medium text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]"
        >
          <AppIcons.Preview className="h-3.5 w-3.5 text-[var(--mio-accent)]" />
          <span>{node.previewMode ? "重载离线预览" : "切换离线预览"}</span>
        </button>
      </EntityCard>

      <EntityCard className="flex flex-col gap-3">
        <div className="flex items-center justify-between">
          <span className="text-[13.5px] font-semibold text-[var(--mio-text)]">已保存节点</span>
          <button
            type="button"
            onClick={handleAddNode}
            className="mio-tactile inline-flex h-7 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)] px-2.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
          >
            <AppIcons.NewChat className="h-3.5 w-3.5" />
            <span>新增</span>
          </button>
        </div>

        <div className="flex flex-col gap-1.5">
          {node.nodes.map((item) => {
            const active = item.id === node.activeNodeId;
            return (
              <div
                key={item.id}
                onClick={() => node.selectNode(item.id)}
                className={`flex cursor-pointer items-center justify-between gap-2 rounded-[11px] border px-3 py-2 transition-colors ${
                  active
                    ? "border-[var(--mio-accent)]/60 bg-[var(--mio-accent-soft)]/50"
                    : "border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/40 hover:bg-[var(--mio-surface-hover)]"
                }`}
              >
                <div className="min-w-0">
                  <div className="truncate text-[13px] font-medium text-[var(--mio-text)]">
                    {item.name}
                  </div>
                  <div className="truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                    {item.baseUrl}
                  </div>
                </div>
                {node.nodes.length > 1 && (
                  <IconButton
                    label="删除节点"
                    size="sm"
                    danger
                    onClick={(e) => {
                      e.stopPropagation();
                      node.removeNode(item.id);
                    }}
                  >
                    <AppIcons.Delete className="h-3.5 w-3.5" />
                  </IconButton>
                )}
              </div>
            );
          })}
        </div>
      </EntityCard>

      <EntityCard className="flex flex-col gap-3">
        <div className="text-[13.5px] font-semibold text-[var(--mio-text)]">连接配置</div>
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
            <span>名称</span>
            <input
              value={name}
              onChange={(e) => setName(e.target.value)}
              className="rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/60 px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
          </label>
          <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
            <span>服务地址</span>
            <input
              value={baseUrl}
              onChange={(e) => setBaseUrl(e.target.value)}
              placeholder="http://127.0.0.1:8765"
              className="rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/60 px-3 py-2 font-mono text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
          </label>
        </div>
        <label className="flex flex-col gap-1 text-[12px] text-[var(--mio-text-muted)]">
          <span>Bearer Token</span>
          <input
            type="password"
            value={token}
            onChange={(e) => setToken(e.target.value)}
            placeholder="留空表示无鉴权"
            className="rounded-[10px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/60 px-3 py-2 font-mono text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
          />
        </label>

        {node.error && (
          <div className="rounded-[10px] bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
            {node.error}
          </div>
        )}

        <div className="flex justify-end">
          <button
            type="button"
            disabled={node.status === "connecting"}
            onClick={handleSaveAndConnect}
            style={{
              boxShadow:
                "inset 0 1px 0 rgba(255,255,255,0.28), 0 4px 12px -4px color-mix(in srgb, var(--mio-accent) 45%, transparent)",
            }}
            className="mio-tactile inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[11px] bg-[var(--mio-accent)] px-4 text-[13px] font-medium text-[var(--mio-accent-fg)] disabled:opacity-50"
          >
            <AppIcons.Online className="h-4 w-4" />
            <span>{node.status === "connecting" ? "连接中…" : "保存并连接"}</span>
          </button>
        </div>
      </EntityCard>
    </div>
  );
}

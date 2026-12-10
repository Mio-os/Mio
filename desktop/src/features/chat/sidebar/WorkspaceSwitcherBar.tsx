import { useEffect, useState } from "react";
import type { Workspace } from "@/api/types";
import { EmptyState } from "@/designsystem/components/EmptyState";
import { IconButton } from "@/designsystem/components/IconButton";
import { AppIcons } from "@/designsystem/icons/AppIcons";

interface WorkspaceSwitcherBarProps {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  connected: boolean;
  onSelectWorkspace: (workspaceId: string) => void;
  onCreateWorkspace: (name: string, path: string) => void;
  onRenameWorkspace: (workspaceId: string, name: string) => void;
  onDeleteWorkspace: (workspaceId: string) => void;
  onNewChat: () => void;
}

function workspaceInitial(ws: Workspace | null): string {
  const ch = ws?.name?.trim().slice(0, 1);
  return ch ? ch.toUpperCase() : "M";
}

/**
 * 侧边栏顶部工作区切换头（对齐安卓 `DrawerWorkspaceBar.kt`）：
 * 左侧为工作区头像 + 当前工作区名 + 下拉箭头；右侧为紧凑「新建对话」按钮。
 */
export function WorkspaceSwitcherBar({
  workspaces,
  activeWorkspaceId,
  connected,
  onSelectWorkspace,
  onCreateWorkspace,
  onRenameWorkspace,
  onDeleteWorkspace,
  onNewChat,
}: WorkspaceSwitcherBarProps) {
  const [modalOpen, setModalOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [newName, setNewName] = useState("");
  const [newPath, setNewPath] = useState("");
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingName, setEditingName] = useState("");

  const activeWs =
    workspaces.find((w) => w.id === activeWorkspaceId) ?? workspaces[0] ?? null;

  useEffect(() => {
    if (!modalOpen) return;
    function onKeyDown(e: KeyboardEvent) {
      if (e.key === "Escape") {
        setModalOpen(false);
        setCreating(false);
        setEditingId(null);
      }
    }
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [modalOpen]);

  function handleCreate() {
    if (!newName.trim() || !newPath.trim()) return;
    onCreateWorkspace(newName.trim(), newPath.trim());
    setNewName("");
    setNewPath("");
    setCreating(false);
    setModalOpen(false);
  }

  function handleCommitRename(id: string) {
    const clean = editingName.trim();
    if (clean) onRenameWorkspace(id, clean);
    setEditingId(null);
  }

  return (
    <>
      <div className="flex items-center gap-1.5 px-3 pb-2.5 pt-3">
        <button
          type="button"
          onClick={() => setModalOpen(true)}
          title={activeWs ? `${activeWs.name} · ${activeWs.path}` : "切换工作区"}
          className="mio-tactile flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 rounded-[13px] px-2 py-1.5 text-left transition-colors hover:bg-[var(--mio-surface-hover)]/80"
        >
          <span
            style={{
              boxShadow:
                "inset 0 1px 0 rgba(255,255,255,0.32), 0 3px 10px -2px color-mix(in srgb, var(--mio-accent) 42%, transparent)",
            }}
            className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[10px] bg-[var(--mio-accent)] text-[13.5px] font-bold text-[var(--mio-accent-fg)]"
          >
            {workspaceInitial(activeWs)}
          </span>
          <span className="min-w-0 flex-1">
            <span className="flex items-center gap-1">
              <span className="truncate text-[13.5px] font-semibold tracking-tight text-[var(--mio-text)]">
                {activeWs?.name || "未选择工作区"}
              </span>
              <AppIcons.ChevronDown className="h-3.5 w-3.5 shrink-0 text-[var(--mio-text-muted)]" />
            </span>
            {activeWs?.path && (
              <span className="block truncate font-mono text-[10.5px] text-[var(--mio-text-muted)]/85">
                {activeWs.path}
              </span>
            )}
          </span>
        </button>

        <IconButton
          label="新建对话"
          size="md"
          disabled={!connected}
          onClick={onNewChat}
          className="shrink-0 rounded-[11px] border border-[var(--mio-border)]/80 bg-[var(--mio-surface)] shadow-[var(--mio-highlight-top),0_1px_3px_rgba(0,0,0,0.04)]"
        >
          <AppIcons.NewChat className="h-4 w-4 text-[var(--mio-accent)]" />
        </IconButton>
      </div>

      {/* 居中工作区切换弹窗（对齐安卓 DrawerWorkspaceSwitcherDialog） */}
      {modalOpen && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-black/30 p-4 backdrop-blur-[3px]"
          onClick={() => {
            setModalOpen(false);
            setCreating(false);
            setEditingId(null);
          }}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            style={{
              boxShadow: "var(--mio-highlight-top), var(--mio-shadow-float)",
            }}
            className="mio-glass-panel w-full max-w-[380px] overflow-hidden rounded-[20px] p-4 text-[var(--mio-text)]"
          >
            <div className="mb-3 flex items-center justify-between">
              <span className="text-[14px] font-semibold">工作区</span>
              <div className="flex items-center gap-1">
                {connected && (
                  <button
                    type="button"
                    onClick={() => setCreating((v) => !v)}
                    className="mio-tactile inline-flex h-7 cursor-pointer items-center gap-1 rounded-full bg-[var(--mio-accent-soft)] px-2.5 text-[11.5px] font-medium text-[var(--mio-accent-soft-fg)]"
                  >
                    <AppIcons.NewChat className="h-3.5 w-3.5" />
                    <span>新建</span>
                  </button>
                )}
                <IconButton label="关闭" size="sm" onClick={() => setModalOpen(false)}>
                  <AppIcons.Close className="h-4 w-4" />
                </IconButton>
              </div>
            </div>

            {creating && (
              <div className="mb-3 flex flex-col gap-2 rounded-[14px] border border-[var(--mio-border)] bg-[var(--mio-surface-container)]/75 p-3">
                <input
                  autoFocus
                  value={newName}
                  onChange={(e) => setNewName(e.target.value)}
                  placeholder="工作区名称"
                  className="rounded-[9px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
                />
                <input
                  value={newPath}
                  onChange={(e) => setNewPath(e.target.value)}
                  placeholder="宿主机目录路径（如 D:\Mine\Project）"
                  onKeyDown={(e) => {
                    if (e.key === "Enter") handleCreate();
                  }}
                  className="rounded-[9px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 font-mono text-[12px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
                />
                <div className="flex justify-end gap-1.5 pt-0.5">
                  <button
                    type="button"
                    onClick={() => setCreating(false)}
                    className="cursor-pointer rounded-[8px] px-2.5 py-1 text-[12px] text-[var(--mio-text-muted)] hover:bg-[var(--mio-surface-hover)]"
                  >
                    取消
                  </button>
                  <button
                    type="button"
                    disabled={!newName.trim() || !newPath.trim()}
                    onClick={handleCreate}
                    className="mio-tactile cursor-pointer rounded-[8px] bg-[var(--mio-accent)] px-3 py-1 text-[12px] font-medium text-[var(--mio-accent-fg)] disabled:opacity-40"
                  >
                    创建并切换
                  </button>
                </div>
              </div>
            )}

            {workspaces.length === 0 ? (
              <EmptyState className="py-6" />
            ) : (
              <ul className="m-0 flex max-h-[300px] list-none flex-col gap-1 overflow-y-auto p-0">
                {workspaces.map((ws) => {
                  const isActive = ws.id === activeWs?.id;
                  const isEditing = editingId === ws.id;
                  return (
                    <li
                      key={ws.id}
                      className={`group flex items-center gap-2.5 rounded-[12px] px-2.5 py-2 transition-colors ${
                        isActive
                          ? "bg-[var(--mio-accent-soft)]/70 text-[var(--mio-accent-soft-fg)]"
                          : "hover:bg-[var(--mio-surface-hover)]/80"
                      }`}
                    >
                      <button
                        type="button"
                        onClick={() => {
                          onSelectWorkspace(ws.id);
                          setModalOpen(false);
                        }}
                        className="flex min-w-0 flex-1 cursor-pointer items-center gap-2.5 text-left"
                      >
                        <span
                          className={`inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] text-[12.5px] font-semibold ${
                            isActive
                              ? "bg-[var(--mio-accent)] text-[var(--mio-accent-fg)]"
                              : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)]"
                          }`}
                        >
                          {workspaceInitial(ws)}
                        </span>
                        <span className="min-w-0 flex-1">
                          {isEditing ? (
                            <input
                              autoFocus
                              value={editingName}
                              onClick={(e) => e.stopPropagation()}
                              onChange={(e) => setEditingName(e.target.value)}
                              onBlur={() => handleCommitRename(ws.id)}
                              onKeyDown={(e) => {
                                if (e.key === "Enter") handleCommitRename(ws.id);
                                if (e.key === "Escape") setEditingId(null);
                              }}
                              className="w-full rounded-[6px] border border-[var(--mio-accent)] bg-[var(--mio-surface)] px-2 py-0.5 text-[12.5px] text-[var(--mio-text)] outline-none"
                            />
                          ) : (
                            <>
                              <span className="block truncate text-[13px] font-medium">
                                {ws.name}
                              </span>
                              <span className="block truncate font-mono text-[10.5px] text-[var(--mio-text-muted)]">
                                {ws.path}
                              </span>
                            </>
                          )}
                        </span>
                      </button>

                      {!isEditing && (
                        <div className="flex shrink-0 items-center gap-0.5">
                          <div className="flex items-center opacity-0 transition-opacity group-hover:opacity-100">
                            <IconButton
                              label="重命名工作区"
                              size="sm"
                              onClick={() => {
                                setEditingId(ws.id);
                                setEditingName(ws.name);
                              }}
                            >
                              <AppIcons.Edit className="h-3 w-3" />
                            </IconButton>
                            {workspaces.length > 1 && (
                              <IconButton
                                label="删除工作区"
                                size="sm"
                                danger
                                onClick={() => onDeleteWorkspace(ws.id)}
                              >
                                <AppIcons.Delete className="h-3 w-3" />
                              </IconButton>
                            )}
                          </div>
                          {isActive && (
                            <span className="ml-1 h-2 w-2 rounded-full bg-[var(--mio-accent)]" />
                          )}
                        </div>
                      )}
                    </li>
                  );
                })}
              </ul>
            )}
          </div>
        </div>
      )}
    </>
  );
}

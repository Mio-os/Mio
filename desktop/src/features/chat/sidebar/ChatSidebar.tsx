import { useMemo, useState } from "react";
import type { ChatSession, Workspace } from "@/api/types";
import { IconButton } from "@/designsystem/components/IconButton";
import { ResizeHandle } from "@/designsystem/components/ResizeHandle";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { SidebarDock } from "@/shell/SidebarDock";
import { useLayoutStore } from "@/store/layoutStore";
import type { AppPage } from "@/store/navStore";
import { WorkspaceSwitcherBar } from "./WorkspaceSwitcherBar";

interface ChatSidebarProps {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  sessions: ChatSession[];
  activeSessionId: string | null;
  activePage: AppPage;
  generatingSessions: Record<string, boolean>;
  connected: boolean;
  nodeLabel: string;
  previewMode: boolean;
  onSelectWorkspace: (workspaceId: string) => void;
  onCreateWorkspace: (name: string, path: string) => void;
  onRenameWorkspace: (workspaceId: string, name: string) => void;
  onDeleteWorkspace: (workspaceId: string) => void;
  onSelectSession: (id: string) => void;
  onRenameSession: (id: string, title: string) => void;
  onTogglePin: (id: string, pinned: boolean) => void;
  onDeleteSession: (id: string) => void;
  onOpenNodePanel: () => void;
  onSelectDockPage: (page: Exclude<AppPage, "chat">) => void;
}

interface SessionGroup {
  label: string;
  items: ChatSession[];
}

function getDateBucketLabel(ts: number): string {
  const now = new Date();
  const startOfToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
  if (ts >= startOfToday) return "今天";
  if (ts >= startOfToday - 86_400_000) return "昨天";
  if (ts >= startOfToday - 7 * 86_400_000) return "7 天内";
  return "更早";
}

function groupSessionsByDate(sessions: ChatSession[]): SessionGroup[] {
  const pinned: ChatSession[] = [];
  const buckets = new Map<string, ChatSession[]>();
  const order = ["今天", "昨天", "7 天内", "更早"];

  for (const s of sessions) {
    if (s.pinned) {
      pinned.push(s);
    } else {
      const label = getDateBucketLabel(s.updatedAt || s.createdAt);
      const list = buckets.get(label) ?? [];
      list.push(s);
      buckets.set(label, list);
    }
  }

  const groups: SessionGroup[] = [];
  if (pinned.length > 0) {
    groups.push({ label: "置顶", items: pinned });
  }
  for (const label of order) {
    const items = buckets.get(label);
    if (items && items.length > 0) {
      groups.push({ label, items });
    }
  }
  return groups;
}

/**
 * 桌面端全局统一左侧栏：
 * 顶部 = 工作区切换头 + 新建对话；
 * 中部 = 当前工作区下的会话列表（置顶 + 日期分组，无搜索框、无顶层助手切换）；
 * 底部 = 节点状态胶囊 + 四格主导航 Dock（主页 / 桌宠 / 创作库 / 设置）。
 */
export function ChatSidebar({
  workspaces,
  activeWorkspaceId,
  sessions,
  activeSessionId,
  activePage,
  generatingSessions,
  connected,
  nodeLabel,
  previewMode,
  onSelectWorkspace,
  onCreateWorkspace,
  onRenameWorkspace,
  onDeleteWorkspace,
  onSelectSession,
  onRenameSession,
  onTogglePin,
  onDeleteSession,
  onOpenNodePanel,
  onSelectDockPage,
}: ChatSidebarProps) {
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");
  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const setSidebarWidth = useLayoutStore((s) => s.setSidebarWidth);
  const resetSidebarWidth = useLayoutStore((s) => s.resetSidebarWidth);

  const groups = useMemo(() => groupSessionsByDate(sessions), [sessions]);

  function startRename(s: ChatSession) {
    setEditingId(s.id);
    setEditingTitle(s.title);
  }

  function commitRename(id: string) {
    const trimmed = editingTitle.trim();
    if (trimmed) onRenameSession(id, trimmed);
    setEditingId(null);
  }

  function renderSessionRow(s: ChatSession) {
    const active = activePage === "chat" && s.id === activeSessionId;
    const running = Boolean(generatingSessions[s.id]);
    return (
      <li key={s.id} className="group relative">
        {editingId === s.id ? (
          <input
            autoFocus
            value={editingTitle}
            onChange={(e) => setEditingTitle(e.target.value)}
            onBlur={() => commitRename(s.id)}
            onKeyDown={(e) => {
              if (e.key === "Enter") commitRename(s.id);
              if (e.key === "Escape") setEditingId(null);
            }}
            className="w-full rounded-[12px] border border-[var(--mio-accent)] bg-[var(--mio-surface)] px-3 py-2 text-[13px] text-[var(--mio-text)] outline-none"
          />
        ) : (
          <div
            onClick={() => onSelectSession(s.id)}
            className={`mio-tactile relative flex cursor-pointer items-center justify-between gap-1.5 rounded-[12px] px-3 py-2 text-[13px] transition-colors ${
              active
                ? "bg-[var(--mio-accent-soft)]/75 font-medium text-[var(--mio-accent-soft-fg)] shadow-[var(--mio-highlight-top)]"
                : "text-[var(--mio-text)] hover:bg-[var(--mio-surface-hover)]/75"
            }`}
          >
            {active && (
              <span className="absolute left-1 top-2.5 bottom-2.5 w-[3px] rounded-full bg-[var(--mio-accent)]" />
            )}
            <span className="flex min-w-0 items-center gap-2 pl-1">
              {running ? (
                <AppIcons.Loading className="h-[18px] w-[18px] shrink-0 animate-spin text-[var(--mio-accent)]" />
              ) : s.pinned ? (
                <AppIcons.Pin className="h-[18px] w-[18px] shrink-0 text-[var(--mio-accent)]" />
              ) : (
                <AppIcons.Chat className="h-[18px] w-[18px] shrink-0 text-[var(--mio-text-muted)]" />
              )}
              <span className="truncate">{s.title || "未命名会话"}</span>
            </span>

            <div
              className="flex shrink-0 items-center opacity-0 transition-opacity duration-150 group-hover:opacity-100"
              onClick={(e) => e.stopPropagation()}
            >
              <IconButton
                label={s.pinned ? "取消置顶" : "置顶"}
                size="sm"
                onClick={() => onTogglePin(s.id, !s.pinned)}
              >
                {s.pinned ? (
                  <AppIcons.Unpin className="h-3 w-3" />
                ) : (
                  <AppIcons.Pin className="h-3 w-3" />
                )}
              </IconButton>
              <IconButton label="重命名" size="sm" onClick={() => startRename(s)}>
                <AppIcons.Edit className="h-3 w-3" />
              </IconButton>
              <IconButton label="删除会话" size="sm" danger onClick={() => onDeleteSession(s.id)}>
                <AppIcons.Delete className="h-3 w-3" />
              </IconButton>
            </div>
          </div>
        )}
      </li>
    );
  }

  return (
    <aside
      style={{ width: `${sidebarWidth}px` }}
      className="relative z-10 flex h-full shrink-0 select-none flex-col border-r border-[var(--mio-border)]/75 bg-[var(--mio-surface-low)]/92 backdrop-blur-xl"
    >
      <ResizeHandle
        side="right"
        onResize={(dx) => setSidebarWidth(useLayoutStore.getState().sidebarWidth + dx)}
        onReset={resetSidebarWidth}
      />
      <WorkspaceSwitcherBar
        workspaces={workspaces}
        activeWorkspaceId={activeWorkspaceId}
        connected={connected}
        onSelectWorkspace={onSelectWorkspace}
        onCreateWorkspace={onCreateWorkspace}
        onRenameWorkspace={onRenameWorkspace}
        onDeleteWorkspace={onDeleteWorkspace}
      />

      <div className="mx-3 mb-2 h-px bg-[var(--mio-border)]/60" />

      <div className="min-h-0 flex-1 overflow-y-auto px-2.5 pb-3">
        {groups.length > 0 && (
          <div className="flex flex-col gap-3">
            {groups.map((group) => (
              <div key={group.label}>
                <div className="px-2.5 pb-1 text-[11px] font-medium text-[var(--mio-text-muted)]/80">
                  {group.label}
                </div>
                <ul className="m-0 flex list-none flex-col gap-0.5 p-0">
                  {group.items.map(renderSessionRow)}
                </ul>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* 底部区：紧凑节点连接状态条 + 四格主导航 Dock */}
      <div className="flex flex-col gap-2 border-t border-[var(--mio-border)]/70 p-2.5">
        <button
          type="button"
          onClick={onOpenNodePanel}
          className="mio-tactile flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] border border-[var(--mio-border)]/70 bg-[var(--mio-surface)]/85 px-2.5 py-1.5 text-left shadow-[var(--mio-highlight-top)] hover:bg-[var(--mio-surface-hover)]"
        >
          <span className="flex min-w-0 items-center gap-2">
            <span
              className={`h-2 w-2 shrink-0 rounded-full ${
                previewMode
                  ? "bg-[var(--mio-accent)]"
                  : connected
                    ? "bg-[var(--mio-success)]"
                    : "bg-[var(--mio-outline)]"
              }`}
            />
            <span className="truncate text-[12px] font-medium text-[var(--mio-text)]">
              {nodeLabel}
            </span>
          </span>
          <AppIcons.Server className="h-[18px] w-[18px] shrink-0 text-[var(--mio-text-muted)]" />
        </button>

        <SidebarDock activePage={activePage} onSelectPage={onSelectDockPage} />
      </div>
    </aside>
  );
}

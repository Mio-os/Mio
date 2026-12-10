import { useEffect, useMemo, useState } from "react";
import type { ChatSession, Workspace } from "@/api/types";
import { EntityIcon } from "@/designsystem/components/EntityIcon";
import { IconButton } from "@/designsystem/components/IconButton";
import { ResizeHandle } from "@/designsystem/components/ResizeHandle";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { SidebarDock } from "@/shell/SidebarDock";
import { useLayoutStore } from "@/store/layoutStore";
import type { AppPage } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import {
  readCachedUserProfile,
  UserProfileModal,
  writeCachedUserProfile,
  type LocalUserProfile,
} from "./UserProfileModal";
import { WorkspaceSwitcherBar } from "./WorkspaceSwitcherBar";

interface ChatSidebarProps {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  sessions: ChatSession[];
  activeSessionId: string | null;
  activePage: AppPage;
  generatingSessions: Record<string, boolean>;
  connected: boolean;
  onSelectWorkspace: (workspaceId: string) => void;
  onCreateWorkspace: (name: string, path: string) => void;
  onRenameWorkspace: (workspaceId: string, name: string) => void;
  onDeleteWorkspace: (workspaceId: string) => void;
  onSelectSession: (id: string) => void;
  onRenameSession: (id: string, title: string) => void;
  onTogglePin: (id: string, pinned: boolean) => void;
  onDeleteSession: (id: string) => void;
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
 * 桌面端主聊天左侧边栏（四层极简结构）：
 * 1. 顶部 = 工作区切换头（无分割线）；
 * 2. 上中 = 当前工作区聊天目录；
 * 3. 下中 = 通透横排四入口（主页 / 桌宠 / 创作库 / 设置）；
 * 4. 底部 = 用户头像与名称（点击弹窗配置名称与个人介绍）。
 */
export function ChatSidebar({
  workspaces,
  activeWorkspaceId,
  sessions,
  activeSessionId,
  activePage,
  generatingSessions,
  connected,
  onSelectWorkspace,
  onCreateWorkspace,
  onRenameWorkspace,
  onDeleteWorkspace,
  onSelectSession,
  onRenameSession,
  onTogglePin,
  onDeleteSession,
  onSelectDockPage,
}: ChatSidebarProps) {
  const client = useNodeStore((s) => s.client);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");
  const [profile, setProfile] = useState<LocalUserProfile>(() => readCachedUserProfile());
  const [profileModalOpen, setProfileModalOpen] = useState(false);

  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const setSidebarWidth = useLayoutStore((s) => s.setSidebarWidth);
  const resetSidebarWidth = useLayoutStore((s) => s.resetSidebarWidth);

  useEffect(() => {
    if (!client) return;
    let cancelled = false;
    client
      .getUserProfile()
      .then((p) => {
        if (cancelled) return;
        const next: LocalUserProfile = {
          name: p.name?.trim() || "Mio 用户",
          persona: p.persona ?? "",
        };
        setProfile(next);
        writeCachedUserProfile(next);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [client]);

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
                : "text-[var(--mio-text)]"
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
    <>
      <aside
        style={{ width: `${sidebarWidth}px` }}
        className="relative z-10 flex h-full shrink-0 select-none flex-col border-r border-[var(--mio-border)]/75 bg-[var(--mio-surface-low)]/92 backdrop-blur-xl"
      >
        <ResizeHandle
          side="right"
          onResize={(dx) => setSidebarWidth(useLayoutStore.getState().sidebarWidth + dx)}
          onReset={resetSidebarWidth}
        />

        {/* 1. 顶部：工作区切换头 */}
        <WorkspaceSwitcherBar
          workspaces={workspaces}
          activeWorkspaceId={activeWorkspaceId}
          connected={connected}
          onSelectWorkspace={onSelectWorkspace}
          onCreateWorkspace={onCreateWorkspace}
          onRenameWorkspace={onRenameWorkspace}
          onDeleteWorkspace={onDeleteWorkspace}
        />

        {/* 2. 上中：当前工作区聊天目录 */}
        <div className="min-h-0 flex-1 overflow-y-auto px-2.5 pb-3 pt-1">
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

        {/* 3. 下中：通透横排四入口（主页 / 桌宠 / 创作库 / 设置） */}
        <div className="border-t border-[var(--mio-border)]/50 pt-1">
          <SidebarDock activePage={activePage} onSelectPage={onSelectDockPage} />
        </div>

        {/* 4. 底部：用户头像与名称（点击弹窗编辑资料） */}
        <button
          type="button"
          onClick={() => setProfileModalOpen(true)}
          className="mio-tactile flex w-full cursor-pointer items-center gap-3 px-4 py-3 text-left"
        >
          <EntityIcon name={profile.name} size={34} shape="circle" accent />
          <div className="min-w-0 flex-1">
            <div className="truncate text-[13.5px] font-semibold text-[var(--mio-text)]">
              {profile.name}
            </div>
            {profile.persona && (
              <div className="truncate text-[11.5px] text-[var(--mio-text-muted)]">
                {profile.persona}
              </div>
            )}
          </div>
        </button>
      </aside>

      <UserProfileModal
        open={profileModalOpen}
        onClose={() => setProfileModalOpen(false)}
        profile={profile}
        onSaved={setProfile}
      />
    </>
  );
}

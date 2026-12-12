import { useEffect, useMemo, useState } from "react";
import type { ChatSession, Workspace } from "@/api/types";
import { ConfirmDialog } from "@/designsystem/components/ConfirmDialog";
import { IconButton } from "@/designsystem/components/IconButton";
import { ResizeHandle } from "@/designsystem/components/ResizeHandle";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useLayoutStore } from "@/store/layoutStore";
import type { AppPage } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { SidebarUserMenu } from "./SidebarUserMenu";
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
  onBranchSession?: (id: string) => void;
  onDeleteSession: (id: string) => void;
  onBatchPinSessions?: (ids: string[], pinned: boolean) => void;
  onBatchDeleteSessions?: (ids: string[]) => void;
  onSelectDockPage: (page: Exclude<AppPage, "chat">) => void;
  widthOverride?: number;
  onResizingChange?: (resizing: boolean) => void;
}

interface SessionGroup {
  key: string;
  label: string;
  items: ChatSession[];
}

function toLocalDayKey(ts: number): { key: string; year: number; month: number; day: number } {
  const d = new Date(ts || Date.now());
  const year = d.getFullYear();
  const month = d.getMonth() + 1;
  const day = d.getDate();
  return {
    key: `${year}-${String(month).padStart(2, "0")}-${String(day).padStart(2, "0")}`,
    year,
    month,
    day,
  };
}

function formatDateHeaderLabel(
  dayInfo: { year: number; month: number; day: number },
  today: Date,
): string {
  const tYear = today.getFullYear();
  const tMonth = today.getMonth() + 1;
  const tDay = today.getDate();
  if (dayInfo.year === tYear && dayInfo.month === tMonth && dayInfo.day === tDay) {
    return "今天";
  }
  const yesterday = new Date(tYear, today.getMonth(), tDay - 1);
  if (
    dayInfo.year === yesterday.getFullYear() &&
    dayInfo.month === yesterday.getMonth() + 1 &&
    dayInfo.day === yesterday.getDate()
  ) {
    return "昨天";
  }
  if (dayInfo.year === tYear) {
    return `${dayInfo.month}月${dayInfo.day}日`;
  }
  return `${dayInfo.year}年${dayInfo.month}月${dayInfo.day}日`;
}

/**
 * 1:1 对齐安卓 `ChatDrawerViewModel` 会话时间线分组：
 * - 置顶分区固定置首；
 * - 其余按真实自然日（今天 / 昨天 / M月d日 / yyyy年M月d日）倒序排列，最新在最上。
 */
function groupSessionsByTimeline(sessions: ChatSession[]): SessionGroup[] {
  const sorted = [...sessions].sort(
    (a, b) => (b.updatedAt || b.createdAt) - (a.updatedAt || a.createdAt),
  );
  const pinned: ChatSession[] = [];
  const dayBuckets = new Map<string, { label: string; items: ChatSession[] }>();
  const today = new Date();

  for (const s of sorted) {
    if (s.pinned) {
      pinned.push(s);
    } else {
      const info = toLocalDayKey(s.updatedAt || s.createdAt);
      let bucket = dayBuckets.get(info.key);
      if (!bucket) {
        bucket = { label: formatDateHeaderLabel(info, today), items: [] };
        dayBuckets.set(info.key, bucket);
      }
      bucket.items.push(s);
    }
  }

  const groups: SessionGroup[] = [];
  if (pinned.length > 0) {
    groups.push({ key: "pinned", label: "置顶", items: pinned });
  }
  const orderedDays = [...dayBuckets.entries()].sort((a, b) => b[0].localeCompare(a[0]));
  for (const [key, bucket] of orderedDays) {
    groups.push({ key, label: bucket.label, items: bucket.items });
  }
  return groups;
}

/**
 * 桌面端主聊天左侧边栏（三层极简结构）：
 * 1. 顶部 = 工作区切换头（无分割线）；
 * 2. 中部 = 当前工作区聊天目录；
 * 3. 左下角 = 用户头像、名称与上下双箭头（点击向上弹出用户信息与 主页/桌宠/创作库/设置 入口）。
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
  onBranchSession,
  onDeleteSession,
  onBatchPinSessions,
  onBatchDeleteSessions,
  onSelectDockPage,
  widthOverride,
  onResizingChange,
}: ChatSidebarProps) {
  const client = useNodeStore((s) => s.client);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");
  const [batchMode, setBatchMode] = useState(false);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [confirmBatchDelete, setConfirmBatchDelete] = useState(false);
  const [profile, setProfile] = useState<LocalUserProfile>(() => readCachedUserProfile());
  const [avatarUrl, setAvatarUrl] = useState<string | null>(null);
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
          hasAvatar: Boolean(p.hasAvatar),
          avatarVersion: p.avatarVersion ?? "",
        };
        setProfile(next);
        writeCachedUserProfile(next);
      })
      .catch(() => {});
    return () => {
      cancelled = true;
    };
  }, [client]);

  useEffect(() => {
    if (!client || !profile.hasAvatar) {
      setAvatarUrl(null);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    client
      .fetchUserAvatarBlob()
      .then((blob) => {
        if (cancelled) return;
        objUrl = URL.createObjectURL(blob);
        setAvatarUrl(objUrl);
      })
      .catch(() => {
        if (!cancelled) setAvatarUrl(null);
      });
    return () => {
      cancelled = true;
      if (objUrl) URL.revokeObjectURL(objUrl);
    };
  }, [client, profile.hasAvatar, profile.avatarVersion]);

  const groups = useMemo(() => groupSessionsByTimeline(sessions), [sessions]);
  const selectedSet = useMemo(() => new Set(selectedIds), [selectedIds]);
  const allSelected = sessions.length > 0 && selectedIds.length === sessions.length;

  useEffect(() => {
    const valid = new Set(sessions.map((s) => s.id));
    setSelectedIds((prev) => prev.filter((id) => valid.has(id)));
    if (sessions.length === 0) setBatchMode(false);
  }, [sessions]);

  function toggleSelectId(id: string) {
    setSelectedIds((prev) => (prev.includes(id) ? prev.filter((x) => x !== id) : [...prev, id]));
  }

  function exitBatchMode() {
    setBatchMode(false);
    setSelectedIds([]);
  }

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
    const checked = selectedSet.has(s.id);
    return (
      <li key={s.id} className="group relative">
        {editingId === s.id && !batchMode ? (
          <input
            autoFocus
            value={editingTitle}
            onChange={(e) => setEditingTitle(e.target.value)}
            onBlur={() => commitRename(s.id)}
            onKeyDown={(e) => {
              if (e.key === "Enter") commitRename(s.id);
              if (e.key === "Escape") setEditingId(null);
            }}
            className="w-full rounded-full border border-[var(--mio-accent)]/75 bg-[var(--mio-surface)] px-3 py-[5px] text-[13px] leading-[20px] text-[var(--mio-text)] outline-none"
          />
        ) : (
          <div
            onClick={() => (batchMode ? toggleSelectId(s.id) : onSelectSession(s.id))}
            style={
              active || (batchMode && checked)
                ? {
                    backgroundColor:
                      "color-mix(in srgb, var(--mio-accent) 7%, var(--mio-surface-elevated))",
                  }
                : undefined
            }
            className={`mio-pressable relative flex cursor-pointer items-center justify-between gap-1.5 rounded-full px-3 py-[5.5px] text-[13px] leading-[20px] transition-colors ${
              active ? "font-medium text-[var(--mio-text)]" : "text-[var(--mio-text)]/88"
            }`}
          >
            {batchMode && (
              <input
                type="checkbox"
                checked={checked}
                onChange={() => toggleSelectId(s.id)}
                onClick={(e) => e.stopPropagation()}
                className="h-3.5 w-3.5 shrink-0 cursor-pointer accent-[var(--mio-accent)]"
              />
            )}
            <span className="min-w-0 flex-1 truncate">{s.title || "新聊天"}</span>

            <div className="flex shrink-0 items-center gap-0.5">
              {running && (
                <span
                  aria-label="运行中"
                  className="mr-0.5 h-1.5 w-1.5 shrink-0 animate-pulse rounded-full bg-[var(--mio-accent)]"
                />
              )}
              {!batchMode && (
                <div
                  className="hidden shrink-0 items-center gap-0.5 group-hover:flex"
                  onClick={(e) => e.stopPropagation()}
                >
                  <IconButton
                    label={s.pinned ? "取消置顶" : "置顶"}
                    size="sm"
                    onClick={() => onTogglePin(s.id, !s.pinned)}
                    className="!h-5 !w-5 rounded-full"
                  >
                    {s.pinned ? (
                      <AppIcons.Unpin className="h-3 w-3" />
                    ) : (
                      <AppIcons.Pin className="h-3 w-3" />
                    )}
                  </IconButton>
                  <IconButton
                    label="重命名"
                    size="sm"
                    onClick={() => startRename(s)}
                    className="!h-5 !w-5 rounded-full"
                  >
                    <AppIcons.Edit className="h-3 w-3" />
                  </IconButton>
                  {onBranchSession && (
                    <IconButton
                      label="创建分支"
                      size="sm"
                      onClick={() => onBranchSession(s.id)}
                      className="!h-5 !w-5 rounded-full"
                    >
                      <AppIcons.Branch className="h-3 w-3" />
                    </IconButton>
                  )}
                  <IconButton
                    label="删除会话"
                    size="sm"
                    danger
                    onClick={() => onDeleteSession(s.id)}
                    className="!h-5 !w-5 rounded-full"
                  >
                    <AppIcons.Delete className="h-3 w-3" />
                  </IconButton>
                </div>
              )}
            </div>
          </div>
        )}
      </li>
    );
  }

  const appliedWidth = widthOverride ?? sidebarWidth;

  return (
    <>
      <aside
        style={{ width: `${appliedWidth}px` }}
        className="mio-slot-panel relative z-10 flex h-full shrink-0 select-none flex-col rounded-[18px]"
      >
        <ResizeHandle
          side="right"
          onResize={(dx) => setSidebarWidth(useLayoutStore.getState().sidebarWidth + dx)}
          onReset={resetSidebarWidth}
          onDraggingChange={onResizingChange}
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

        {/* 2. 上中：当前工作区时间线会话目录（1:1 对齐安卓：置顶 + 自然日统一主题色分区头 + 无左图标扁胶囊行） */}
        {batchMode && (
          <div className="mx-2 mb-1 flex items-center justify-between rounded-[10px] border border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/55 px-2.5 py-1 text-[11.5px]">
            <span className="text-[var(--mio-text-muted)]">
              已选 {selectedIds.length}/{sessions.length}
            </span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => setSelectedIds(allSelected ? [] : sessions.map((s) => s.id))}
                className="cursor-pointer font-medium text-[var(--mio-accent)]"
              >
                {allSelected ? "全不选" : "全选"}
              </button>
              <button
                type="button"
                onClick={exitBatchMode}
                className="cursor-pointer text-[var(--mio-text-muted)]"
              >
                完成
              </button>
            </div>
          </div>
        )}

        <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto px-2 pb-3 pt-0.5">
          {groups.length > 0 && (
            <div className="flex flex-col gap-1">
              {groups.map((group, gi) => (
                <div key={group.key}>
                  <div className="flex items-center justify-between px-3 pb-1 pt-2.5 text-[12px] font-medium text-[var(--mio-accent)]">
                    <span>{group.label}</span>
                    {gi === 0 && (onBatchPinSessions || onBatchDeleteSessions) && !batchMode && (
                      <IconButton
                        label="批量管理会话"
                        size="sm"
                        onClick={() => setBatchMode(true)}
                        className="!h-5 !w-5 rounded-full opacity-70"
                      >
                        <AppIcons.BatchSelect className="h-3 w-3" />
                      </IconButton>
                    )}
                  </div>
                  <ul className="m-0 flex list-none flex-col gap-1 p-0">
                    {group.items.map(renderSessionRow)}
                  </ul>
                </div>
              ))}
            </div>
          )}
        </div>

        {batchMode && selectedIds.length > 0 && (
          <div className="mx-2 mb-1.5 flex items-center justify-between gap-1 rounded-[11px] border border-[var(--mio-border)]/80 bg-[var(--mio-surface-container)]/70 px-2 py-1.5 text-[11.5px]">
            <div className="flex items-center gap-1">
              {onBatchPinSessions && (
                <>
                  <button
                    type="button"
                    onClick={() => {
                      onBatchPinSessions(selectedIds, true);
                      exitBatchMode();
                    }}
                    className="mio-pressable cursor-pointer rounded-md border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2 py-0.5 text-[var(--mio-text)]"
                  >
                    置顶
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      onBatchPinSessions(selectedIds, false);
                      exitBatchMode();
                    }}
                    className="mio-pressable cursor-pointer rounded-md border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2 py-0.5 text-[var(--mio-text-muted)]"
                  >
                    取消置顶
                  </button>
                </>
              )}
            </div>
            {onBatchDeleteSessions && (
              <button
                type="button"
                onClick={() => setConfirmBatchDelete(true)}
                className="mio-pressable cursor-pointer rounded-md border border-[var(--mio-danger)]/40 bg-[var(--mio-danger-soft)] px-2 py-0.5 font-medium text-[var(--mio-danger)]"
              >
                删除({selectedIds.length})
              </button>
            )}
          </div>
        )}

        {/* 3. 左下角：用户头像名称 + 上下双箭头（点击向上弹出账户与功能菜单） */}
        <SidebarUserMenu
          profile={profile}
          avatarUrl={avatarUrl}
          onSelectPage={onSelectDockPage}
          onEditProfile={() => setProfileModalOpen(true)}
        />
      </aside>

      <UserProfileModal
        open={profileModalOpen}
        onClose={() => setProfileModalOpen(false)}
        profile={profile}
        avatarUrl={avatarUrl}
        onSaved={setProfile}
      />

      <ConfirmDialog
        open={confirmBatchDelete}
        title="批量删除会话"
        description={`确定永久删除已选中的 ${selectedIds.length} 个会话及其全部消息记录？此操作不可撤销。`}
        confirmLabel="确认删除"
        danger
        onConfirm={() => {
          const ids = [...selectedIds];
          setConfirmBatchDelete(false);
          exitBatchMode();
          onBatchDeleteSessions?.(ids);
        }}
        onClose={() => setConfirmBatchDelete(false)}
      />
    </>
  );
}

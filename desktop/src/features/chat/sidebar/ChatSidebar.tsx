import {
  AppIcons,
  Checkbox,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ResizeHandle,
  Surface,
  Z_CLASS,
} from "@/designsystem";
import { useEffect, useMemo, useState } from "react";
import type { ChatSession, Workspace } from "@/api/types";
import { useLayoutStore } from "@/store/layoutStore";
import type { AppPage } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";
import { groupSessionsByTimeline } from "./sidebarTimeline";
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
  onCreateWorkspace: (name: string, path: string) => Promise<string | null>;
  onRenameWorkspace: (workspaceId: string, name: string) => void;
  onUpdateWorkspaceAvatar?: (workspaceId: string, avatar: string | null) => void;
  onDeleteWorkspace: (workspaceId: string) => void;
  onSelectSession: (id: string) => void;
  onRenameSession: (id: string, title: string) => void;
  onTogglePin: (id: string, pinned: boolean) => void;
  onBranchSession?: (id: string) => void;
  onDeleteSession: (id: string) => void;
  onBatchPinSessions?: (ids: string[], pinned: boolean) => void;
  onBatchDeleteSessions?: (ids: string[]) => void;
  widthOverride?: number;
  /** 移动端滑出抽屉态启用实底浮层，杜绝底层正文与按钮透字 */
  opaque?: boolean;
  onResizingChange?: (resizing: boolean) => void;
}

/**
 * 桌面端主聊天左侧边栏（三层极简结构）：
 * 1. 顶部 = 工作区切换头（无分割线）；
 * 2. 中部 = 当前工作区时间线会话目录（支持右键菜单、悬浮快捷钮与批量管理）；
 * 3. 左下角 = 用户头像、名称与个人资料编辑弹窗入口。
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
  onUpdateWorkspaceAvatar,
  onDeleteWorkspace,
  onSelectSession,
  onRenameSession,
  onTogglePin,
  onBranchSession,
  onDeleteSession,
  onBatchPinSessions,
  onBatchDeleteSessions,
  widthOverride,
  opaque = false,
  onResizingChange,
}: ChatSidebarProps) {
  const client = useNodeStore((s) => s.client);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");
  const [batchMode, setBatchMode] = useState(false);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [confirmBatchDelete, setConfirmBatchDelete] = useState(false);
  const [ctxMenu, setCtxMenu] = useState<{ session: ChatSession; x: number; y: number } | null>(
    null,
  );
  const [profile, setProfile] = useState<LocalUserProfile>(() => readCachedUserProfile());
  const [avatarUrl, setAvatarUrl] = useState<string | null>(null);
  const [profileModalOpen, setProfileModalOpen] = useState(false);

  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const setSidebarWidth = useLayoutStore((s) => s.setSidebarWidth);
  const resetSidebarWidth = useLayoutStore((s) => s.resetSidebarWidth);

  const profileRev = usePageCacheStore(
    (s) => (s.scopeRevisions.user_profile ?? 0) + (s.scopeRevisions.all ?? 0),
  );

  useEffect(() => {
    if (!client) {
      setProfile({ name: "Mio 用户", persona: "", hasAvatar: false, avatarVersion: "" });
      setAvatarUrl(null);
      return;
    }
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
      .catch(() => {
        if (!cancelled) {
          setProfile({ name: "Mio 用户", persona: "", hasAvatar: false, avatarVersion: "" });
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, profileRev]);

  useEffect(() => {
    if (!client || !profile.hasAvatar) {
      setAvatarUrl(null);
      return;
    }
    let cancelled = false;
    let objUrl: string | null = null;
    setAvatarUrl(null);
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

  useEffect(() => {
    if (!ctxMenu) return;
    const close = () => setCtxMenu(null);
    window.addEventListener("mousedown", close);
    window.addEventListener("resize", close);
    return () => {
      window.removeEventListener("mousedown", close);
      window.removeEventListener("resize", close);
    };
  }, [ctxMenu]);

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
            onContextMenu={(e) => {
              if (batchMode) return;
              e.preventDefault();
              setCtxMenu({
                session: s,
                x: Math.min(e.clientX, window.innerWidth - 176),
                y: Math.min(e.clientY, window.innerHeight - 210),
              });
            }}
            style={
              active || (batchMode && checked)
                ? {
                    backgroundColor:
                      "color-mix(in srgb, var(--mio-accent) 7%, var(--mio-surface-elevated))",
                  }
                : undefined
            }
            className={`mio-pressable relative flex items-center justify-between gap-1 rounded-full transition-colors ${
              batchMode ? "pl-2.5" : ""
            }`}
          >
            {batchMode && (
              <Checkbox
                checked={checked}
                stopPropagation
                label={`选择会话 ${s.title || s.id}`}
                onChange={() => toggleSelectId(s.id)}
              />
            )}
            <button
              type="button"
              onClick={() => (batchMode ? toggleSelectId(s.id) : onSelectSession(s.id))}
              aria-current={active ? "page" : undefined}
              aria-pressed={batchMode ? checked : undefined}
              title={s.title || "新对话"}
              className={`flex min-w-0 flex-1 cursor-pointer items-center gap-1.5 rounded-full py-[5.5px] text-left text-[13px] leading-[20px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--mio-accent)]/60 ${
                batchMode ? "pl-1 pr-3" : "px-3"
              } ${active ? "font-medium text-[var(--mio-text)]" : "text-[var(--mio-text)]/88"}`}
            >
              <span className="min-w-0 flex-1 truncate">{s.title || "新对话"}</span>
              {running && (
                <span
                  aria-label="运行中"
                  className="mr-0.5 h-1.5 w-1.5 shrink-0 animate-pulse rounded-full bg-[var(--mio-accent)]"
                />
              )}
            </button>

            {!batchMode && (
              <div
                className="hidden shrink-0 items-center gap-0.5 pr-1.5 group-hover:flex group-focus-within:flex"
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
        )}
      </li>
    );
  }

  const appliedWidth = widthOverride ?? sidebarWidth;

  return (
    <>
      <Surface
        style={{ width: `${appliedWidth}px` }}
        as="aside"
        slot={opaque ? "float" : "panel"}
        opaque={opaque}
        className="relative z-10 flex h-full shrink-0 select-none flex-col rounded-[18px]"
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
          onUpdateWorkspaceAvatar={onUpdateWorkspaceAvatar}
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
          {groups.length === 0 ? (
            <EmptyState className="h-full py-10" />
          ) : (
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

        {/* 3. 左下角：用户头像与个人资料编辑入口 */}
        <SidebarUserMenu
          profile={profile}
          avatarUrl={avatarUrl}
          onEditProfile={() => setProfileModalOpen(true)}
        />
      </Surface>

      {ctxMenu && (
        <Surface
          style={{ left: ctxMenu.x, top: ctxMenu.y }}
          onMouseDown={(e) => e.stopPropagation()}
          slot="float"
          className={`mio-pop-in fixed ${Z_CLASS.modal} flex w-[164px] flex-col gap-0.5 rounded-[14px] p-1.5 text-[12.5px]`}
        >
          {(onBatchPinSessions || onBatchDeleteSessions) && (
            <button
              type="button"
              onClick={() => {
                setBatchMode(true);
                setSelectedIds([ctxMenu.session.id]);
                setCtxMenu(null);
              }}
              className="mio-pressable flex cursor-pointer items-center gap-2 rounded-[9px] px-2.5 py-1.5 text-left text-[var(--mio-text)]"
            >
              <AppIcons.BatchSelect className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
              <span>多选</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => {
              onTogglePin(ctxMenu.session.id, !ctxMenu.session.pinned);
              setCtxMenu(null);
            }}
            className="mio-pressable flex cursor-pointer items-center gap-2 rounded-[9px] px-2.5 py-1.5 text-left text-[var(--mio-text)]"
          >
            {ctxMenu.session.pinned ? (
              <AppIcons.Unpin className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
            ) : (
              <AppIcons.Pin className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
            )}
            <span>{ctxMenu.session.pinned ? "取消置顶" : "置顶"}</span>
          </button>
          <button
            type="button"
            onClick={() => {
              startRename(ctxMenu.session);
              setCtxMenu(null);
            }}
            className="mio-pressable flex cursor-pointer items-center gap-2 rounded-[9px] px-2.5 py-1.5 text-left text-[var(--mio-text)]"
          >
            <AppIcons.Edit className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
            <span>重命名</span>
          </button>
          {onBranchSession && (
            <button
              type="button"
              onClick={() => {
                onBranchSession(ctxMenu.session.id);
                setCtxMenu(null);
              }}
              className="mio-pressable flex cursor-pointer items-center gap-2 rounded-[9px] px-2.5 py-1.5 text-left text-[var(--mio-text)]"
            >
              <AppIcons.Branch className="h-3.5 w-3.5 text-[var(--mio-text-muted)]" />
              <span>创建分支</span>
            </button>
          )}
          <button
            type="button"
            onClick={() => {
              onDeleteSession(ctxMenu.session.id);
              setCtxMenu(null);
            }}
            className="mio-pressable flex cursor-pointer items-center gap-2 rounded-[9px] px-2.5 py-1.5 text-left text-[var(--mio-danger)]"
          >
            <AppIcons.Delete className="h-3.5 w-3.5" />
            <span>删除</span>
          </button>
        </Surface>
      )}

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

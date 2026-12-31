import {
  AppIcons,
  Button,
  Checkbox,
  ConfirmDialog,
  EmptyState,
  getActiveAppliedStylePack,
  IconButton,
  OptionRow,
  pushEscapeHandler,
  ResizeHandle,
  Surface,
  TextInput,
  useStylePackChatStage,
  Z_CLASS,
} from "@/designsystem";
import { useEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import type { ChatSession, Workspace } from "@/api/types";
import { useUserAvatarUrl } from "@/shared";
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
  onRenameWorkspace: (workspaceId: string, name: string) => Promise<string | null> | void;
  onUpdateWorkspaceAvatar?: (workspaceId: string, avatar: string | null) => Promise<string | null> | void;
  onDeleteWorkspace: (workspaceId: string) => Promise<string | null> | void;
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
  /** 移动端抽屉右上角关闭回调 */
  onCloseDrawer?: () => void;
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
  onCloseDrawer,
  onResizingChange,
}: ChatSidebarProps) {
  const client = useNodeStore((s) => s.client);
  const activeNodeId = useNodeStore((s) => s.activeNodeId);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingTitle, setEditingTitle] = useState("");
  const [batchMode, setBatchMode] = useState(false);
  const [selectedIds, setSelectedIds] = useState<string[]>([]);
  const [confirmBatchDelete, setConfirmBatchDelete] = useState(false);
  const [ctxMenu, setCtxMenu] = useState<{ session: ChatSession; x: number; y: number } | null>(
    null,
  );
  const [profile, setProfile] = useState<LocalUserProfile>(() =>
    readCachedUserProfile(activeNodeId),
  );
  const avatarUrl = useUserAvatarUrl(
    client,
    activeNodeId,
    Boolean(profile.hasAvatar),
    profile.avatarVersion ?? "",
  );
  const [profileModalOpen, setProfileModalOpen] = useState(false);

  const sidebarWidth = useLayoutStore((s) => s.sidebarWidth);
  const setSidebarWidth = useLayoutStore((s) => s.setSidebarWidth);
  const resetSidebarWidth = useLayoutStore((s) => s.resetSidebarWidth);

  const profileRev = usePageCacheStore(
    (s) => (s.scopeRevisions.user_profile ?? 0) + (s.scopeRevisions.all ?? 0),
  );

  useEffect(() => {
    setProfile(readCachedUserProfile(activeNodeId));
    if (!client) {
      return;
    }
    const capturedNodeId = activeNodeId;
    let cancelled = false;
    client
      .getUserProfile()
      .then((p) => {
        if (cancelled || useNodeStore.getState().activeNodeId !== capturedNodeId) return;
        const next: LocalUserProfile = {
          name: p.name?.trim() || "Mio 用户",
          persona: p.persona ?? "",
          hasAvatar: Boolean(p.hasAvatar),
          avatarVersion: p.avatarVersion ?? "",
        };
        setProfile(next);
        writeCachedUserProfile(next, capturedNodeId);
      })
      .catch(() => {
        if (!cancelled && useNodeStore.getState().activeNodeId === capturedNodeId) {
          setProfile(readCachedUserProfile(capturedNodeId));
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, activeNodeId, profileRev]);

  const groups = useMemo(() => groupSessionsByTimeline(sessions), [sessions]);
  const selectedSet = useMemo(() => new Set(selectedIds), [selectedIds]);
  const allSelected = sessions.length > 0 && selectedIds.length === sessions.length;

  useEffect(() => {
    const valid = new Set(sessions.map((s) => s.id));
    setSelectedIds((prev) => prev.filter((id) => valid.has(id)));
    if (sessions.length === 0) setBatchMode(false);
  }, [sessions]);

  const ctxMenuRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!ctxMenu) return;
    const onOutside = (e: Event) => {
      if (ctxMenuRef.current?.contains(e.target as Node | null)) return;
      setCtxMenu(null);
    };
    const close = () => setCtxMenu(null);
    const popEscape = pushEscapeHandler(close);
    window.addEventListener("pointerdown", onOutside, true);
    window.addEventListener("mousedown", onOutside, true);
    window.addEventListener("resize", close);
    return () => {
      popEscape();
      window.removeEventListener("pointerdown", onOutside, true);
      window.removeEventListener("mousedown", onOutside, true);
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
          <TextInput
            autoFocus
            value={editingTitle}
            onChange={(e) => setEditingTitle(e.target.value)}
            onBlur={() => commitRename(s.id)}
            onKeyDown={(e) => {
              if (e.key === "Enter") commitRename(s.id);
              if (e.key === "Escape") {
                e.preventDefault();
                setEditingId(null);
              }
            }}
            className="rounded-mio-pill border-[var(--mio-accent)]/75 px-3 py-mio-sm text-mio-base leading-[20px]"
          />
        ) : (
          <div
            onContextMenu={(e) => {
              if (batchMode) return;
              e.preventDefault();
              const edgeGap = getActiveAppliedStylePack().tokens.baselines.viewportEdgeGapPx;
              setCtxMenu({
                session: s,
                x: Math.max(
                  edgeGap,
                  Math.min(e.clientX, window.innerWidth - 164 - edgeGap),
                ),
                y: Math.max(
                  edgeGap,
                  Math.min(e.clientY, window.innerHeight - 216 - edgeGap),
                ),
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
            className={`mio-pressable relative flex items-center justify-between gap-1 rounded-mio-pill transition-colors ${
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
            <Button
              variant="ghost"
              pill
              pressFeedback="none"
              onClick={() => (batchMode ? toggleSelectId(s.id) : onSelectSession(s.id))}
              aria-current={active ? "page" : undefined}
              aria-pressed={batchMode ? checked : undefined}
              title={s.title || "新对话"}
              className={`h-auto min-w-0 flex-1 justify-start gap-1.5 border-0 py-mio-sm text-left text-mio-base leading-[20px] outline-none focus-visible:ring-2 focus-visible:ring-[var(--mio-accent)]/60 ${
                batchMode ? "pl-1 pr-3" : "px-3"
              } ${active ? "font-medium text-[var(--mio-text)]" : "font-normal text-[var(--mio-text)]/88"}`}
            >
              <span className="min-w-0 flex-1 truncate">{s.title || "新对话"}</span>
              {running && (
                <span
                  aria-label="运行中"
                  className="mr-0.5 h-1.5 w-1.5 shrink-0 animate-pulse rounded-mio-pill bg-[var(--mio-accent)]"
                />
              )}
            </Button>

            {!batchMode && (
              <div
                className="mio-hover-reveal flex shrink-0 items-center gap-0.5 pr-1.5"
                onClick={(e) => e.stopPropagation()}
              >
                <IconButton
                  label={s.pinned ? "取消置顶" : "置顶"}
                  size="sm"
                  onClick={() => onTogglePin(s.id, !s.pinned)}
                  className="h-7 w-7 rounded-mio-pill"
                >
                  {s.pinned ? (
                    <AppIcons.Unpin className="h-3.5 w-3.5" />
                  ) : (
                    <AppIcons.Pin className="h-3.5 w-3.5" />
                  )}
                </IconButton>
                <IconButton
                  label="重命名"
                  size="sm"
                  onClick={() => startRename(s)}
                  className="h-7 w-7 rounded-mio-pill"
                >
                  <AppIcons.Edit className="h-3.5 w-3.5" />
                </IconButton>
                {onBranchSession && (
                  <IconButton
                    label="创建分支"
                    size="sm"
                    onClick={() => onBranchSession(s.id)}
                    className="h-7 w-7 rounded-mio-pill"
                  >
                    <AppIcons.Branch className="h-3.5 w-3.5" />
                  </IconButton>
                )}
                <IconButton
                  label="删除会话"
                  size="sm"
                  danger
                  onClick={() => onDeleteSession(s.id)}
                  className="h-7 w-7 rounded-mio-pill"
                >
                  <AppIcons.Delete className="h-3.5 w-3.5" />
                </IconButton>
              </div>
            )}
          </div>
        )}
      </li>
    );
  }

  const appliedWidth = widthOverride ?? sidebarWidth;
  const SidebarFrame = useStylePackChatStage("ChatSidebarFrame");

  return (
    <>
      <SidebarFrame
        collapsed={false}
        mobile={opaque}
        floating={opaque}
        widthPx={appliedWidth}
        resizeHandleSlot={
          !opaque ? (
            <ResizeHandle
              side="right"
              onResize={(dx) => setSidebarWidth(useLayoutStore.getState().sidebarWidth + dx)}
              onReset={resetSidebarWidth}
              onDraggingChange={onResizingChange}
            />
          ) : undefined
        }
        headerSlot={
          <div className="flex items-center">
            <div className="min-w-0 flex-1">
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
            </div>
            {onCloseDrawer && (
              <IconButton label="关闭会话列表" size="sm" onClick={onCloseDrawer} className="mr-2.5 h-8 w-8 shrink-0 rounded-mio-pill">
                <AppIcons.Close className="h-4 w-4" />
              </IconButton>
            )}
          </div>
        }
        searchSlot={
          batchMode ? (
            <div className="mx-2 mb-1 flex items-center justify-between rounded-mio-sm border-mio-hairline border-[var(--mio-border)]/75 bg-[var(--mio-surface-container)]/55 px-2.5 py-1 text-mio-xs">
              <span className="text-[var(--mio-text-muted)]">已选 {selectedIds.length}/{sessions.length}</span>
              <div className="flex items-center gap-2">
                <Button variant="ghost" size="xs" onClick={() => setSelectedIds(allSelected ? [] : sessions.map((s) => s.id))} className="h-auto px-1 py-0 text-mio-xs font-medium text-[var(--mio-accent)]">
                  {allSelected ? "全不选" : "全选"}
                </Button>
                <Button variant="ghost" size="xs" onClick={exitBatchMode} className="h-auto px-1 py-0 text-mio-xs text-[var(--mio-text-muted)]">完成</Button>
              </div>
            </div>
          ) : undefined
        }
        contentSlot={
          <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto px-2 pb-3 pt-0.5">
            {groups.length === 0 ? (
              <EmptyState className="h-full py-10" />
            ) : (
              <div className="flex flex-col gap-1">
                {groups.map((group, gi) => (
                  <div key={group.key}>
                    <div className="flex items-center justify-between px-3 pb-1 pt-2.5 text-mio-sm font-medium text-[var(--mio-accent)]">
                      <span>{group.label}</span>
                      {gi === 0 && (onBatchPinSessions || onBatchDeleteSessions) && !batchMode && (
                        <IconButton label="批量管理会话" size="sm" onClick={() => setBatchMode(true)} className="h-7 w-7 rounded-mio-pill opacity-75">
                          <AppIcons.BatchSelect className="h-3.5 w-3.5" />
                        </IconButton>
                      )}
                    </div>
                    <ul className="m-0 flex list-none flex-col gap-1 p-0">{group.items.map(renderSessionRow)}</ul>
                  </div>
                ))}
              </div>
            )}
          </div>
        }
        footerSlot={
          <>
            {batchMode && selectedIds.length > 0 && (
              <Surface slot="controlInset" radius="md" className="mx-2 mb-1.5 flex items-center justify-between gap-1 px-2 py-1.5 text-mio-xs">
                <div className="flex items-center gap-1">
                  {onBatchPinSessions && (
                    <>
                      <Button size="xs" variant="secondary" onClick={() => { onBatchPinSessions(selectedIds, true); exitBatchMode(); }}>置顶</Button>
                      <Button size="xs" variant="secondary" onClick={() => { onBatchPinSessions(selectedIds, false); exitBatchMode(); }}>取消置顶</Button>
                    </>
                  )}
                </div>
                {onBatchDeleteSessions && (
                  <Button size="xs" variant="danger" onClick={() => setConfirmBatchDelete(true)}>删除({selectedIds.length})</Button>
                )}
              </Surface>
            )}
            <SidebarUserMenu profile={profile} avatarUrl={avatarUrl} onEditProfile={() => setProfileModalOpen(true)} />
          </>
        }
      />

      {ctxMenu &&
        typeof document !== "undefined" &&
        createPortal(
          <Surface
            ref={ctxMenuRef}
            style={{ left: ctxMenu.x, top: ctxMenu.y }}
            onPointerDown={(e) => e.stopPropagation()}
            onMouseDown={(e) => e.stopPropagation()}
            slot="dialogSurface"
            className={`mio-pop-in fixed ${Z_CLASS.modalPopover} flex w-[164px] flex-col gap-0.5 rounded-mio-lg p-1.5`}
          >
            {(onBatchPinSessions || onBatchDeleteSessions) && (
              <OptionRow
                leading={<AppIcons.BatchSelect className="h-3.5 w-3.5" />}
                title="多选"
                onClick={() => {
                  setBatchMode(true);
                  setSelectedIds([ctxMenu.session.id]);
                  setCtxMenu(null);
                }}
              />
            )}
            <OptionRow
              leading={
                ctxMenu.session.pinned ? (
                  <AppIcons.Unpin className="h-3.5 w-3.5" />
                ) : (
                  <AppIcons.Pin className="h-3.5 w-3.5" />
                )
              }
              title={ctxMenu.session.pinned ? "取消置顶" : "置顶"}
              onClick={() => {
                onTogglePin(ctxMenu.session.id, !ctxMenu.session.pinned);
                setCtxMenu(null);
              }}
            />
            <OptionRow
              leading={<AppIcons.Edit className="h-3.5 w-3.5" />}
              title="重命名"
              onClick={() => {
                startRename(ctxMenu.session);
                setCtxMenu(null);
              }}
            />
            {onBranchSession && (
              <OptionRow
                leading={<AppIcons.Branch className="h-3.5 w-3.5" />}
                title="创建分支"
                onClick={() => {
                  onBranchSession(ctxMenu.session.id);
                  setCtxMenu(null);
                }}
              />
            )}
            <OptionRow
              danger
              leading={<AppIcons.Delete className="h-3.5 w-3.5" />}
              title="删除"
              onClick={() => {
                onDeleteSession(ctxMenu.session.id);
                setCtxMenu(null);
              }}
            />
          </Surface>,
          document.body,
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

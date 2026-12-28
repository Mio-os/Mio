import { useEffect, useMemo, useRef, useState } from "react";
import type { HostDirectoryListing, HostDirectoryRoots } from "@/api/configTypes";
import type { Workspace } from "@/api/types";
import {
  AppIcons,
  Button,
  ConfirmDialog,
  EmptyState,
  EntityIcon,
  FieldLabel,
  IconButton,
  ModalDialog,
  showToast,
  StatusBanner,
  TextInput,
} from "@/designsystem";
import { HostDirectoryBrowserPanel, useClientScope } from "@/shared";
import { useChatStore } from "@/store/chatStore";
import { useNodeStore } from "@/store/nodeStore";

interface WorkspaceSwitcherBarProps {
  workspaces: Workspace[];
  activeWorkspaceId: string | null;
  connected: boolean;
  onSelectWorkspace: (workspaceId: string) => void;
  onCreateWorkspace: (name: string, path: string) => Promise<string | null>;
  onRenameWorkspace: (workspaceId: string, name: string) => Promise<string | null> | void;
  onUpdateWorkspaceAvatar?: (workspaceId: string, avatar: string | null) => Promise<string | null> | void;
  onDeleteWorkspace: (workspaceId: string) => Promise<string | null> | void;
}

const EMPTY_ROOTS: HostDirectoryRoots = {
  osName: "",
  defaultPath: "",
  roots: [],
  hostAccessGranted: true,
};

function tailFolderName(path: string): string {
  const clean = path.replace(/[\\/]+$/, "");
  const parts = clean.split(/[\\/]/).filter(Boolean);
  return parts[parts.length - 1] ?? "";
}

/**
 * 侧边栏顶部工作区切换头（1:1 对齐安卓 `DrawerWorkspaceHeaderBar`）：
 * - 顶栏：圆形 `EntityIcon`（40px）+ 工作区名称 + 下拉箭头（不放多余按钮）；
 * - 点击打开整窗居中 `ModalDialog` 切换列表，弹窗右上角带 `+` 触发；
 * - 点击 `+` 打开整窗居中 `HostDirectoryBrowserPanel` 选择真实宿主机文件夹创建工作区。
 */
export function WorkspaceSwitcherBar({
  workspaces,
  activeWorkspaceId,
  connected,
  onSelectWorkspace,
  onCreateWorkspace,
  onRenameWorkspace,
  onUpdateWorkspaceAvatar,
  onDeleteWorkspace,
}: WorkspaceSwitcherBarProps) {
  const client = useNodeStore((s) => s.client);
  const scope = useClientScope(client);
  const allSessions = useChatStore((s) => s.sessions);

  const [switcherOpen, setSwitcherOpen] = useState(false);
  const [switcherError, setSwitcherError] = useState<string | null>(null);
  const [editingId, setEditingId] = useState<string | null>(null);
  const [editingName, setEditingName] = useState("");
  const [deleteTarget, setDeleteTarget] = useState<Workspace | null>(null);
  const [avatarTargetId, setAvatarTargetId] = useState<string | null>(null);
  const avatarInputRef = useRef<HTMLInputElement>(null);

  // 新建工作区（真实宿主机目录浏览）状态
  const [createOpen, setCreateOpen] = useState(false);
  const [wsName, setWsName] = useState("");
  const [selectedPath, setSelectedPath] = useState("");
  const [roots, setRoots] = useState<HostDirectoryRoots>(EMPTY_ROOTS);
  const [listing, setListing] = useState<HostDirectoryListing>({
    currentPath: "",
    entries: [],
    canCreate: false,
  });
  const [dirLoaded, setDirLoaded] = useState(false);
  const [dirLoading, setDirLoading] = useState(false);
  const [dirCreating, setDirCreating] = useState(false);
  const [submittingWs, setSubmittingWs] = useState(false);
  const [dirError, setDirError] = useState<string | null>(null);

  useEffect(() => {
    scope.invalidateChannel("browse");
    scope.invalidateChannel("createDir");
    scope.invalidateChannel("submit");
    scope.invalidateChannel("wsRename");
    scope.invalidateChannel("wsAvatar");
    scope.invalidateChannel("wsDelete");
    setSwitcherOpen(false);
    setSwitcherError(null);
    setCreateOpen(false);
    setEditingId(null);
    setDeleteTarget(null);
    setAvatarTargetId(null);
    setDirLoading(false);
    setDirCreating(false);
    setSubmittingWs(false);
    setDirError(null);
    return () => {
      scope.invalidateChannel("wsRename");
      scope.invalidateChannel("wsAvatar");
      scope.invalidateChannel("wsDelete");
    };
  }, [client, scope]);

  // 对齐安卓 ChatDrawerViewModel：按各工作区最近会话活跃度降序排列
  const sortedWorkspaces = useMemo(() => {
    const latestMap = new Map<string, number>();
    for (const s of allSessions) {
      const wsId = s.config?.workspaceId || workspaces[0]?.id || "";
      const ts = s.updatedAt || s.createdAt || 0;
      if (ts > (latestMap.get(wsId) ?? 0)) latestMap.set(wsId, ts);
    }
    return [...workspaces].sort((a, b) => (latestMap.get(b.id) ?? 0) - (latestMap.get(a.id) ?? 0));
  }, [workspaces, allSessions]);

  const activeWs = workspaces.find((w) => w.id === activeWorkspaceId) ?? workspaces[0] ?? null;

  async function openCreateDialog() {
    setSwitcherOpen(false);
    setCreateOpen(true);
    setWsName("");
    setSelectedPath("");
    setDirLoaded(false);
    setDirError(null);
    const run = scope.beginChannel("browse");
    if (!run) {
      setDirLoading(false);
      setDirError("未连接节点");
      return;
    }
    setDirLoading(true);
    try {
      const r = await run.client.browseHostRoots("");
      if (!run.isCurrent()) return;
      const start = r.defaultPath || r.roots[0]?.path || "";
      const ls = await run.client.listHostDirectories(start, "", false);
      if (!run.isCurrent()) return;
      const resolved = ls.currentPath || start;
      setRoots(r);
      setListing(ls);
      setSelectedPath(resolved);
      setDirLoaded(true);
      setDirError(ls.error ?? null);
    } catch (e) {
      run.apply(() => setDirError(e instanceof Error ? e.message : "读取目录失败"));
    } finally {
      run.apply(() => setDirLoading(false));
    }
  }

  async function browseDir(path: string) {
    const run = scope.beginChannel("browse");
    if (!run) { setDirError("当前未连接到服务器节点"); return; }
    setDirLoading(true);
    setDirError(null);
    try {
      const ls = await run.client.listHostDirectories(path, "", false);
      if (!run.isCurrent()) return;
      const resolved = ls.currentPath || path;
      setListing(ls);
      setSelectedPath(resolved);
      setDirLoaded(true);
      setDirError(ls.error ?? null);
      if (!wsName.trim() && resolved) {
        setWsName(tailFolderName(resolved));
      }
    } catch (e) {
      run.apply(() => setDirError(e instanceof Error ? e.message : "读取目录失败"));
    } finally {
      run.apply(() => setDirLoading(false));
    }
  }

  async function handleCreateSubdir(folderName: string) {
    if (dirCreating) return;
    const parent = listing.currentPath || selectedPath;
    const run = scope.beginChannel("createDir");
    if (!run || !parent) {
      throw new Error("当前未连接到服务器节点或目录尚未就绪");
    }
    setDirCreating(true);
    try {
      let createdPath: string | null;
      try {
        createdPath = await run.client.createHostDirectory(parent, folderName, "");
      } catch (e) {
        if (!run.isCurrent()) return;
        throw e instanceof Error ? e : new Error("新建文件夹失败");
      }
      if (!run.isCurrent()) return;
      if (!createdPath) {
        throw new Error("新建文件夹失败，请检查名称与权限");
      }
      await browseDir(createdPath);
    } finally {
      run.apply(() => setDirCreating(false));
    }
  }

  async function handleRefreshDir() {
    const run = scope.beginChannel("browse");
    if (!run) { setDirError("当前未连接到服务器节点"); return; }
    setDirLoading(true);
    setDirError(null);
    try {
      const [r, ls] = await Promise.all([
        run.client.browseHostRoots(""),
        run.client.listHostDirectories(listing.currentPath || selectedPath, "", false),
      ]);
      if (!run.isCurrent()) return;
      setRoots(r);
      setListing(ls);
      setSelectedPath(ls.currentPath || selectedPath);
      setDirError(ls.error ?? null);
    } catch (e) {
      run.apply(() => setDirError(e instanceof Error ? e.message : "刷新目录失败"));
    } finally {
      run.apply(() => setDirLoading(false));
    }
  }

  async function handleConfirmCreate() {
    const cleanName = wsName.trim();
    const cleanPath = selectedPath.trim();
    if (!cleanName || !cleanPath || submittingWs) return;
    const run = scope.beginChannel("submit");
    if (!run) { setDirError("当前未连接到服务器节点"); return; }
    setSubmittingWs(true);
    setDirError(null);
    try {
      const err = await onCreateWorkspace(cleanName, cleanPath);
      run.apply(() => {
        if (err) {
          setDirError(err);
        } else {
          setCreateOpen(false);
        }
      });
    } finally {
      run.apply(() => setSubmittingWs(false));
    }
  }

  function handleAvatarPicked(file: File | undefined) {
    if (!file || !avatarTargetId || !onUpdateWorkspaceAvatar) return;
    if (file.size > 8 * 1024 * 1024) {
      showToast("头像图片超过 8 MB 上限", "error");
      setAvatarTargetId(null);
      return;
    }
    const targetId = avatarTargetId;
    const capturedNodeId = useNodeStore.getState().activeNodeId;
    const reader = new FileReader();
    reader.onload = () => {
      if (useNodeStore.getState().activeNodeId !== capturedNodeId) return;
      const raw = typeof reader.result === "string" ? reader.result : "";
      if (!raw) return;
      if (file.size <= 256 * 1024 || file.type === "image/gif") {
        void applyWorkspaceAvatar(targetId, raw);
        return;
      }
      const img = new Image();
      img.onload = () => {
        if (useNodeStore.getState().activeNodeId !== capturedNodeId) return;
        if (img.width <= 0 || img.height <= 0) {
          void applyWorkspaceAvatar(targetId, raw);
          return;
        }
        const maxEdge = 256;
        const scale = Math.min(1, maxEdge / Math.max(img.width, img.height));
        const w = Math.max(1, Math.round(img.width * scale));
        const h = Math.max(1, Math.round(img.height * scale));
        const canvas = document.createElement("canvas");
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext("2d");
        if (!ctx) {
          void applyWorkspaceAvatar(targetId, raw);
          return;
        }
        ctx.drawImage(img, 0, 0, w, h);
        void applyWorkspaceAvatar(targetId, canvas.toDataURL("image/jpeg", 0.85));
      };
      img.onerror = () => {
        if (useNodeStore.getState().activeNodeId === capturedNodeId) {
          void applyWorkspaceAvatar(targetId, raw);
        }
      };
      img.src = raw;
    };
    reader.onerror = () => {
      showToast("读取工作区头像图片失败", "error");
    };
    reader.readAsDataURL(file);
    setAvatarTargetId(null);
  }

  async function applyWorkspaceAvatar(id: string, avatar: string | null) {
    if (!onUpdateWorkspaceAvatar) return;
    const run = scope.beginChannel("wsAvatar");
    if (!run) { setSwitcherError("当前未连接到服务器节点"); return; }
    setSwitcherError(null);
    const err = await onUpdateWorkspaceAvatar(id, avatar);
    if (err) run.apply(() => setSwitcherError(err));
  }

  async function commitRename(id: string) {
    const clean = editingName.trim();
    setEditingId(null);
    if (!clean) return;
    const run = scope.beginChannel("wsRename");
    if (!run) { setSwitcherError("当前未连接到服务器节点"); return; }
    setSwitcherError(null);
    const err = await onRenameWorkspace(id, clean);
    if (err) run.apply(() => setSwitcherError(err));
  }

  return (
    <>
      <Button
        variant="ghost"
        onClick={() => setSwitcherOpen(true)}
        title={activeWs ? `${activeWs.name} · ${activeWs.path}` : "切换工作区"}
        className="flex h-auto w-full justify-start gap-3 rounded-none border-0 px-4 py-3 text-left transition-colors"
      >
        <EntityIcon
          name={activeWs?.name || "W"}
          image={activeWs?.avatar}
          size={40}
          shape="circle"
        />
        <span className="min-w-0 flex-1 truncate text-mio-md font-semibold tracking-tight text-[var(--mio-text)]">
          {activeWs?.name || "工作区"}
        </span>
        <AppIcons.ChevronDown className="h-mio-icon-md w-mio-icon-md shrink-0 text-[var(--mio-text-muted)]" />
      </Button>

      {/* 居中工作区切换弹窗（挂到 document.body，全窗居中） */}
      <ModalDialog
        open={switcherOpen}
        onClose={() => {
          setSwitcherOpen(false);
          setSwitcherError(null);
          setEditingId(null);
        }}
        maxWidthClass="max-w-[var(--mio-dialog-w-sm)]"
      >
        <div className="flex h-[52px] shrink-0 items-center justify-between border-b-mio-hairline border-[var(--mio-border)]/70 pl-5 pr-3">
          <span className="text-mio-md font-semibold text-[var(--mio-text)]">工作区</span>
          {connected && (
            <IconButton label="新建工作区" size="sm" onClick={() => void openCreateDialog()}>
              <AppIcons.Add className="h-mio-icon-md w-mio-icon-md" />
            </IconButton>
          )}
        </div>
        {switcherError && (
          <div className="px-3 pt-2.5">
            <StatusBanner error={switcherError} onDismiss={() => setSwitcherError(null)} />
          </div>
        )}

        <input
          ref={avatarInputRef}
          type="file"
          accept="image/*"
          className="hidden"
          onChange={(e) => {
            handleAvatarPicked(e.target.files?.[0]);
            e.target.value = "";
          }}
        />
        <div className="mio-scroll-hidden min-h-0 flex-1 overflow-y-auto p-2.5">
          {sortedWorkspaces.length === 0 ? (
            <EmptyState className="py-8" />
          ) : (
            <ul className="m-0 flex list-none flex-col gap-1 p-0">
              {sortedWorkspaces.map((ws) => {
                const isActive = ws.id === activeWs?.id;
                const isEditing = editingId === ws.id;
                return (
                  <li
                    key={ws.id}
                    className="group flex items-center gap-3 rounded-mio-lg px-2.5 py-2 transition-colors"
                  >
                    {isEditing ? (
                      <div className="flex min-w-0 flex-1 items-center gap-3 text-left">
                        <EntityIcon
                          name={ws.name}
                          image={ws.avatar}
                          size={44}
                          shape="circle"
                        />
                        <span className="min-w-0 flex-1">
                          <input
                            autoFocus
                            value={editingName}
                            onChange={(e) => setEditingName(e.target.value)}
                            onBlur={() => void commitRename(ws.id)}
                            onKeyDown={(e) => {
                              if (e.key === "Enter") {
                                e.preventDefault();
                                void commitRename(ws.id);
                              } else if (e.key === "Escape") {
                                e.preventDefault();
                                e.stopPropagation();
                                setEditingId(null);
                              }
                            }}
                            className="mio-field w-full border-[var(--mio-accent)] px-2 py-0.5 text-mio-base"
                          />
                        </span>
                      </div>
                    ) : (
                      <Button
                        variant="ghost"
                        onClick={() => {
                          onSelectWorkspace(ws.id);
                          setSwitcherOpen(false);
                        }}
                        className="flex h-auto min-w-0 flex-1 justify-start gap-3 border-0 px-0 py-0 text-left font-normal"
                      >
                        <EntityIcon
                          name={ws.name}
                          image={ws.avatar}
                          size={44}
                          shape="circle"
                        />
                        <span className="min-w-0 flex-1">
                          <span className="flex items-center gap-1.5">
                            <span className="truncate text-mio-md font-medium text-[var(--mio-text)]">
                              {ws.name}
                            </span>
                            {isActive && (
                              <span className="h-2 w-2 shrink-0 rounded-mio-pill bg-[var(--mio-success)]" />
                            )}
                          </span>
                          {ws.path && (
                            <span className="block truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
                              {ws.path}
                            </span>
                          )}
                        </span>
                      </Button>
                    )}

                    {!isEditing && (
                      <div className="mio-hover-reveal flex shrink-0 items-center gap-0.5">
                        {onUpdateWorkspaceAvatar && (
                          <>
                            <IconButton
                              label={ws.avatar ? "更换头像" : "设置工作区头像"}
                              size="sm"
                              onClick={() => {
                                setAvatarTargetId(ws.id);
                                avatarInputRef.current?.click();
                              }}
                            >
                              <AppIcons.Image className="h-3.5 w-3.5" />
                            </IconButton>
                            {ws.avatar && (
                              <IconButton
                                label="清除工作区头像"
                                size="sm"
                                onClick={() => void applyWorkspaceAvatar(ws.id, null)}
                              >
                                <AppIcons.Close className="h-3.5 w-3.5" />
                              </IconButton>
                            )}
                          </>
                        )}
                        <IconButton
                          label="重命名工作区"
                          size="sm"
                          onClick={() => {
                            setEditingId(ws.id);
                            setEditingName(ws.name);
                          }}
                        >
                          <AppIcons.Edit className="h-3.5 w-3.5" />
                        </IconButton>
                        {workspaces.length > 1 && (
                          <IconButton
                            label="删除工作区"
                            size="sm"
                            danger
                            onClick={() => setDeleteTarget(ws)}
                          >
                            <AppIcons.Delete className="h-3.5 w-3.5" />
                          </IconButton>
                        )}
                      </div>
                    )}
                  </li>
                );
              })}
            </ul>
          )}
        </div>
      </ModalDialog>

      {/* 居中新建工作区弹窗（内嵌公共宿主机文件夹浏览器） */}
      <ModalDialog
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        maxWidthClass="max-w-[var(--mio-dialog-w-lg)]"
      >
        <HostDirectoryBrowserPanel
          title="新建工作区"
          loaded={dirLoaded}
          loading={dirLoading}
          creating={dirCreating}
          roots={roots}
          listing={listing}
          errorText={dirError}
          onBrowse={(p) => void browseDir(p)}
          onRefresh={() => void handleRefreshDir()}
          onCreateDirectory={handleCreateSubdir}
          onClose={() => setCreateOpen(false)}
          topContent={
            <FieldLabel label="工作区名称">
              <TextInput
                value={wsName}
                onChange={(e) => setWsName(e.target.value)}
                placeholder="输入名称或点击下方目录自动填充"
              />
            </FieldLabel>
          }
          footer={
            <div className="flex items-center justify-between gap-3">
              <span className="truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
                {selectedPath || "请选择目录"}
              </span>
              <div className="flex shrink-0 items-center gap-2">
                <Button variant="ghost" size="sm" onClick={() => setCreateOpen(false)}>
                  取消
                </Button>
                <Button
                  variant="primary"
                  size="sm"
                  disabled={!wsName.trim() || !selectedPath.trim() || submittingWs}
                  onClick={() => void handleConfirmCreate()}
                >
                  {submittingWs ? "创建中…" : "创建"}
                </Button>
              </div>
            </div>
          }
        />
      </ModalDialog>

      <ConfirmDialog
        open={deleteTarget !== null}
        title="删除工作区"
        description={
          deleteTarget
            ? `确定删除工作区「${deleteTarget.name}」？此操作仅移除登记与工作区记忆，不会删除磁盘上的原始文件。`
            : undefined
        }
        confirmLabel="确认删除"
        danger
        onConfirm={async () => {
          if (!deleteTarget) return;
          const run = scope.beginChannel("wsDelete");
          if (!run) throw new Error("当前未连接到服务器节点");
          const targetId = deleteTarget.id;
          setSwitcherError(null);
          const err = await onDeleteWorkspace(targetId);
          if (!run.isCurrent()) return;
          if (err) throw new Error(err);
          setDeleteTarget(null);
        }}
        onClose={() => setDeleteTarget(null)}
      />
    </>
  );
}

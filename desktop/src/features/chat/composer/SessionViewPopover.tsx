import { useState } from "react";
import type { HostDirectoryListing, HostDirectoryRoots } from "@/api/configTypes";
import { HostDirectoryBrowserPanel } from "@/shared/hostfs/HostDirectoryBrowserPanel";
import { NodeFilePreviewModal } from "@/shared/hostfs/NodeFilePreviewModal";
import { ModalDialog } from "@/designsystem/components/ModalDialog";
import { Popover } from "@/designsystem/components/Popover";
import { AppIcons } from "@/designsystem/icons/AppIcons";
import { useChatStore } from "@/store/chatStore";
import type { SessionViewMode } from "@/store/navStore";
import { useNodeStore } from "@/store/nodeStore";
import { usePageCacheStore } from "@/store/pageCacheStore";

export type { SessionViewMode };

interface SessionViewPopoverProps {
  open: boolean;
  onClose: () => void;
  view: SessionViewMode;
  onSelectView: (v: SessionViewMode) => void;
  workspacePath: string;
}

const VIEW_ROWS: { id: SessionViewMode; label: string; Icon: typeof AppIcons.ViewChat }[] = [
  { id: "chat", label: "对话", Icon: AppIcons.ViewChat },
  { id: "observer", label: "实况", Icon: AppIcons.ViewObserver },
  { id: "trace", label: "轨迹", Icon: AppIcons.ViewTrace },
  { id: "stats", label: "统计", Icon: AppIcons.ViewStats },
];

function compactPath(path: string): string {
  const trimmed = path.replace(/[\\/]+$/, "");
  if (!trimmed) return "默认目录";
  if (trimmed.length <= 26) return trimmed;
  const idx = Math.max(trimmed.lastIndexOf("/"), trimmed.lastIndexOf("\\"));
  return idx > 0 ? `...${trimmed.slice(idx)}` : trimmed.slice(-26);
}

/**
 * 左上角会话视图菜单（1:1 对齐安卓 `SessionViewMenu.kt`：对话 / 轨迹 / 统计 + 工作目录文件浏览）。
 */
export function SessionViewPopover({
  open,
  onClose,
  view,
  onSelectView,
  workspacePath,
}: SessionViewPopoverProps) {
  const client = useNodeStore((s) => s.client);
  const [dirModalOpen, setDirModalOpen] = useState(false);
  const [roots, setRoots] = useState<HostDirectoryRoots>({
    osName: "",
    defaultPath: "",
    roots: [],
    hostAccessGranted: true,
  });
  const [listing, setListing] = useState<HostDirectoryListing>({
    currentPath: workspacePath,
    entries: [],
    canCreate: false,
  });
  const [loaded, setLoaded] = useState(false);
  const [loading, setLoading] = useState(false);
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [previewFile, setPreviewFile] = useState<{ path: string; name: string } | null>(null);

  async function browse(targetPath: string) {
    if (!client) return;
    setLoading(true);
    setError(null);
    try {
      const ls = await client.listHostDirectories(targetPath, "", true);
      setListing(ls);
      setLoaded(true);
      setError(ls.error ?? null);
    } catch (e) {
      setError(e instanceof Error ? e.message : "读取目录失败");
    } finally {
      setLoading(false);
    }
  }

  async function openDirectoryBrowser() {
    onClose();
    setDirModalOpen(true);
    if (!client) {
      setError("未连接节点");
      return;
    }
    setLoaded(false);
    setLoading(true);
    setError(null);
    try {
      const r = await client.browseHostRoots("");
      setRoots(r);
      const start = workspacePath || r.defaultPath || r.roots[0]?.path || "";
      const ls = await client.listHostDirectories(start, "", true);
      setListing(ls);
      setLoaded(true);
      setError(ls.error ?? null);
    } catch (e) {
      setError(e instanceof Error ? e.message : "读取目录失败");
    } finally {
      setLoading(false);
    }
  }

  async function createDir(folderName: string) {
    if (!client || !listing.currentPath) return;
    setCreating(true);
    try {
      const created = await client.createHostDirectory(listing.currentPath, folderName, "");
      if (created) await browse(created);
    } finally {
      setCreating(false);
    }
  }

  return (
    <>
      <Popover open={open} onClose={onClose} align="left" side="bottom" widthClass="w-[232px]">
        <div className="flex flex-col gap-0.5 p-1">
          {VIEW_ROWS.map(({ id, label, Icon }) => {
            const active = view === id;
            return (
              <button
                key={id}
                type="button"
                onMouseEnter={() => {
                  if (id === "chat") return;
                  const { client: c, activeNodeId } = useNodeStore.getState();
                  const sid = useChatStore.getState().activeSessionId;
                  if (c && sid) {
                    void usePageCacheStore.getState().ensureSessionInsights(c, activeNodeId, sid, {
                      includeSubagents: id === "observer",
                      includeNet: id === "trace",
                    });
                  }
                }}
                onClick={() => {
                  onSelectView(id);
                  onClose();
                }}
                className={`mio-pressable flex w-full cursor-pointer items-center justify-between gap-2.5 rounded-[11px] px-3 py-2 text-left text-[13px] transition-colors ${
                  active
                    ? "bg-[var(--mio-accent-soft)]/70 font-medium text-[var(--mio-accent-soft-fg)]"
                    : "text-[var(--mio-text)]"
                }`}
              >
                <span className="flex items-center gap-2.5">
                  <Icon className="h-[18px] w-[18px]" />
                  <span>{label}</span>
                </span>
                {active && <AppIcons.Copied className="h-4 w-4 text-[var(--mio-accent)]" />}
              </button>
            );
          })}

          <div className="my-1 h-px bg-[var(--mio-border)]/70" />

          <button
            type="button"
            onClick={() => void openDirectoryBrowser()}
            className="mio-pressable flex w-full cursor-pointer items-center justify-between gap-2 rounded-[11px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)] transition-colors"
          >
            <span className="flex min-w-0 items-center gap-2.5">
              <AppIcons.Workspace className="h-[18px] w-[18px] shrink-0 text-[var(--mio-text-muted)]" />
              <span className="min-w-0">
                <span className="block leading-tight">工作目录</span>
                <span className="block truncate font-mono text-[11px] text-[var(--mio-text-muted)]">
                  {compactPath(workspacePath)}
                </span>
              </span>
            </span>
            <AppIcons.ChevronRight className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)] opacity-60" />
          </button>
        </div>
      </Popover>

      <ModalDialog
        open={dirModalOpen}
        onClose={() => setDirModalOpen(false)}
        maxWidthClass="max-w-[540px]"
      >
        <HostDirectoryBrowserPanel
          title="工作目录"
          loaded={loaded}
          loading={loading}
          creating={creating}
          roots={roots}
          listing={listing}
          errorText={error}
          onBrowse={(p) => void browse(p)}
          onRefresh={() => void browse(listing.currentPath || workspacePath || roots.defaultPath)}
          onCreateDirectory={createDir}
          onOpenFile={(entry) => setPreviewFile({ path: entry.path, name: entry.name })}
          onClose={() => setDirModalOpen(false)}
        />
      </ModalDialog>

      <NodeFilePreviewModal
        open={previewFile !== null}
        path={previewFile?.path ?? ""}
        title={previewFile?.name}
        onClose={() => setPreviewFile(null)}
      />
    </>
  );
}

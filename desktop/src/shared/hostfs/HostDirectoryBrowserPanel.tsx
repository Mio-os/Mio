import { useEffect, useRef, useState, type ReactNode } from "react";
import type { HostDirectoryEntry, HostDirectoryListing, HostDirectoryRoots } from "@/api/configTypes";
import { AppIcons, EmptyState, IconButton } from "@/designsystem";

interface HostDirectoryBrowserPanelProps {
  title: string;
  loaded: boolean;
  loading: boolean;
  creating: boolean;
  roots: HostDirectoryRoots;
  listing: HostDirectoryListing;
  errorText?: string | null;
  onBrowse: (path: string) => void;
  onRefresh: () => void;
  onCreateDirectory: (folderName: string) => Promise<void>;
  onOpenFile?: (entry: HostDirectoryEntry) => void;
  onClose?: () => void;
  topContent?: ReactNode;
  footer?: ReactNode;
}

export function splitBreadcrumbs(rawPath: string): { label: string; path: string }[] {
  const trimmed = rawPath.trim();
  if (!trimmed) return [];

  if (/^(\\\\|\/\/)[^\\/]+/.test(trimmed)) {
    const parts = trimmed.replace(/^[\\/]+/, "").split(/[\\/]+/).filter(Boolean);
    if (parts.length === 0) return [];
    if (parts.length === 1) {
      const hostRoot = `\\\\${parts[0]}`;
      return [{ label: hostRoot, path: hostRoot }];
    }
    const shareRoot = `\\\\${parts[0]}\\${parts[1]}`;
    const crumbs: { label: string; path: string }[] = [{ label: shareRoot, path: shareRoot }];
    let acc = shareRoot;
    for (let i = 2; i < parts.length; i++) {
      acc = `${acc}\\${parts[i]}`;
      crumbs.push({ label: parts[i], path: acc });
    }
    return crumbs;
  }

  const isWindows = /^[a-zA-Z]:/.test(trimmed);
  const sep = isWindows ? "\\" : "/";
  const normalized = trimmed.replace(/[\\/]+/g, sep);
  const parts = normalized.split(sep).filter(Boolean);
  const crumbs: { label: string; path: string }[] = [];
  if (!isWindows) {
    crumbs.push({ label: "/", path: "/" });
  }
  let acc = "";
  for (let i = 0; i < parts.length; i++) {
    const part = parts[i];
    if (isWindows && i === 0) {
      acc = `${part}\\`;
    } else if (isWindows) {
      acc = acc.endsWith("\\") ? `${acc}${part}` : `${acc}\\${part}`;
    } else {
      acc = `${acc}/${part}`;
    }
    crumbs.push({ label: part, path: acc });
  }
  return crumbs;
}

/**
 * 全站统一宿主机文件夹浏览器公共组件（1:1 对齐安卓 `HostDirectoryBrowserPanel.kt`）。
 * 供「新建工作区」选目录及后续「工作目录文件浏览」共用。
 */
export function HostDirectoryBrowserPanel({
  title,
  loaded,
  loading,
  creating,
  roots,
  listing,
  errorText,
  onBrowse,
  onRefresh,
  onCreateDirectory,
  onOpenFile,
  onClose,
  topContent,
  footer,
}: HostDirectoryBrowserPanelProps) {
  const [showNewFolder, setShowNewFolder] = useState(false);
  const [folderName, setFolderName] = useState("");
  const [createError, setCreateError] = useState<string | null>(null);
  const breadcrumbRef = useRef<HTMLDivElement | null>(null);

  const crumbs = splitBreadcrumbs(listing.currentPath);

  useEffect(() => {
    const el = breadcrumbRef.current;
    if (!el) return;

    const scrollToEnd = () => {
      el.scrollLeft = Math.max(0, el.scrollWidth - el.clientWidth);
    };

    scrollToEnd();
    const rafId =
      typeof requestAnimationFrame === "function" ? requestAnimationFrame(scrollToEnd) : 0;

    let ro: ResizeObserver | null = null;
    if (el.clientWidth === 0 && typeof ResizeObserver === "function") {
      ro = new ResizeObserver(() => {
        if (el.clientWidth > 0) {
          scrollToEnd();
          ro?.disconnect();
          ro = null;
        }
      });
      ro.observe(el);
    }

    return () => {
      if (rafId && typeof cancelAnimationFrame === "function") {
        cancelAnimationFrame(rafId);
      }
      ro?.disconnect();
    };
  }, [listing.currentPath, loaded]);

  useEffect(() => {
    setCreateError(null);
  }, [listing.currentPath]);

  async function submitNewFolder() {
    const clean = folderName.trim();
    if (!clean || creating) return;
    setCreateError(null);
    try {
      await onCreateDirectory(clean);
      setFolderName("");
      setShowNewFolder(false);
    } catch (err) {
      setCreateError(err instanceof Error ? err.message : String(err));
    }
  }

  return (
    <div className="flex w-full flex-col">
      {/* 顶栏：标题 + 新建文件夹 + 刷新 */}
      <div className="flex h-[52px] items-center justify-between border-b border-[var(--mio-border)]/70 px-4">
        <span className="truncate text-[15px] font-semibold text-[var(--mio-text)]">{title}</span>
        <div className="flex items-center gap-1">
          <IconButton
            label="新建文件夹"
            size="sm"
            disabled={!listing.canCreate || creating || loading}
            onClick={() => {
              setCreateError(null);
              setShowNewFolder((v) => !v);
            }}
          >
            <AppIcons.Add className="h-4 w-4" />
          </IconButton>
          <IconButton label="刷新目录" size="sm" disabled={loading} onClick={onRefresh}>
            <AppIcons.Refresh className={`h-4 w-4 ${loading ? "animate-spin" : ""}`} />
          </IconButton>
          {onClose && (
            <IconButton label="关闭" size="sm" onClick={onClose}>
              <AppIcons.Close className="h-4 w-4" />
            </IconButton>
          )}
        </div>
      </div>

      {topContent && (
        <div className="border-b border-[var(--mio-border)]/70 px-4 py-3">{topContent}</div>
      )}

      {/* 快捷根目录胶囊 */}
      {roots.roots.length > 0 && (
        <div className="flex items-center gap-1.5 overflow-x-auto border-b border-[var(--mio-border)]/50 px-4 py-2">
          {roots.roots.map((r) => {
            const active = listing.currentPath === r.path;
            return (
              <button
                key={r.id}
                type="button"
                onClick={() => onBrowse(r.path)}
                className={`mio-tactile shrink-0 cursor-pointer rounded-full px-2.5 py-1 text-[11.5px] transition-colors ${
                  active
                    ? "bg-[var(--mio-accent-soft)] font-medium text-[var(--mio-accent-soft-fg)]"
                    : "bg-[var(--mio-surface-container)] text-[var(--mio-text-muted)] hover:text-[var(--mio-text)]"
                }`}
              >
                {r.label}
              </button>
            );
          })}
        </div>
      )}

      {/* 面包屑路径条 */}
      <div
        ref={breadcrumbRef}
        aria-label="当前路径"
        className="flex items-center gap-1 overflow-x-auto border-b border-[var(--mio-border)]/70 bg-[var(--mio-surface-low)]/65 px-4 py-2 font-mono text-[11.5px] text-[var(--mio-text-muted)]"
      >
        {crumbs.length === 0 ? (
          <span>{listing.currentPath || "/"}</span>
        ) : (
          crumbs.map((c, idx) => (
            <span key={c.path} className="flex shrink-0 items-center gap-1">
              {idx > 0 && <AppIcons.ChevronRight className="h-3 w-3 opacity-50" />}
              <button
                type="button"
                aria-current={idx === crumbs.length - 1 ? "location" : undefined}
                onClick={() => onBrowse(c.path)}
                className={`cursor-pointer rounded px-1 py-0.5 transition-colors hover:text-[var(--mio-text)] ${
                  idx === crumbs.length - 1 ? "font-semibold text-[var(--mio-text)]" : ""
                }`}
              >
                {c.label}
              </button>
            </span>
          ))
        )}
      </div>

      {/* 内联新建子文件夹条 */}
      {showNewFolder && (
        <div className="flex flex-col gap-1.5 border-b border-[var(--mio-border)]/70 bg-[var(--mio-surface-container)]/50 px-4 py-2">
          <div className="flex items-center gap-2">
            <input
              autoFocus
              value={folderName}
              onChange={(e) => {
                setFolderName(e.target.value);
                if (createError) setCreateError(null);
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") void submitNewFolder();
                if (e.key === "Escape") {
                  setCreateError(null);
                  setShowNewFolder(false);
                }
              }}
              placeholder="输入新文件夹名"
              className="min-w-0 flex-1 rounded-[9px] border border-[var(--mio-border)] bg-[var(--mio-surface)] px-2.5 py-1.5 text-[12.5px] text-[var(--mio-text)] outline-none focus:border-[var(--mio-accent)]"
            />
            <button
              type="button"
              disabled={!folderName.trim() || creating}
              onClick={() => void submitNewFolder()}
              className="mio-tactile cursor-pointer rounded-[9px] bg-[var(--mio-accent)] px-3 py-1.5 text-[12px] font-medium text-[var(--mio-accent-fg)] disabled:opacity-45"
            >
              创建
            </button>
          </div>
          {createError && (
            <div role="alert" className="text-[11.5px] text-[var(--mio-danger)]">
              {createError}
            </div>
          )}
        </div>
      )}

      {/* 目录列表主体 */}
      <div className="h-[280px] overflow-y-auto px-2 py-1.5">
        {errorText ? (
          <div className="m-2 flex items-center justify-between gap-3 rounded-[10px] bg-[var(--mio-danger-soft)] px-3 py-2 text-[12px] text-[var(--mio-danger)]">
            <span className="min-w-0 flex-1">{errorText}</span>
            <button
              type="button"
              onClick={onRefresh}
              className="mio-tactile shrink-0 cursor-pointer rounded-full border border-[var(--mio-danger)]/35 px-2.5 py-0.5 text-[11.5px] font-medium"
            >
              重试
            </button>
          </div>
        ) : !loaded || loading ? (
          <div className="flex h-full items-center justify-center">
            <AppIcons.Loading className="h-5 w-5 animate-spin text-[var(--mio-accent)]" />
          </div>
        ) : (
          <div className="flex flex-col gap-0.5">
            {listing.parentPath && (
              <button
                type="button"
                onClick={() => onBrowse(listing.parentPath!)}
                className="flex cursor-pointer items-center gap-2.5 rounded-[10px] px-3 py-2 text-left text-[13px] text-[var(--mio-text-muted)] transition-colors hover:text-[var(--mio-text)]"
              >
                <AppIcons.ChevronLeft className="h-4 w-4 shrink-0" />
                <span>返回上级</span>
              </button>
            )}

            {listing.entries.length === 0 ? (
              <EmptyState className="py-10" />
            ) : (
              listing.entries.map((entry) => (
                <button
                  key={entry.path}
                  type="button"
                  onClick={() => {
                    if (entry.isDirectory) onBrowse(entry.path);
                    else onOpenFile?.(entry);
                  }}
                  className="flex cursor-pointer items-center justify-between gap-2 rounded-[10px] px-3 py-2 text-left text-[13px] text-[var(--mio-text)] transition-colors"
                >
                  <span className="flex min-w-0 items-center gap-2.5">
                    {entry.isDirectory ? (
                      <AppIcons.Workspace className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    ) : (
                      <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                    )}
                    <span className="truncate">{entry.name}</span>
                  </span>
                  <span className="flex shrink-0 items-center gap-1.5">
                    {entry.hasProjectInstructions && (
                      <span className="rounded-full bg-[var(--mio-accent-soft)] px-2 py-0.5 text-[10.5px] font-medium text-[var(--mio-accent-soft-fg)]">
                        项目
                      </span>
                    )}
                    {entry.isDirectory && (
                      <AppIcons.ChevronRight className="h-3.5 w-3.5 text-[var(--mio-text-muted)] opacity-60" />
                    )}
                  </span>
                </button>
              ))
            )}
          </div>
        )}
      </div>

      {footer && (
        <div className="border-t border-[var(--mio-border)]/70 px-4 py-3">{footer}</div>
      )}
    </div>
  );
}

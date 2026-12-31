import { useEffect, useRef, useState, type ReactNode } from "react";
import type { HostDirectoryEntry, HostDirectoryListing, HostDirectoryRoots } from "@/api/configTypes";
import {
  AppIcons,
  Badge,
  Button,
  ChoiceChip,
  DetailPanelHeader,
  EmptyState,
  IconButton,
  ListRow,
  MenuDivider,
  StatusBanner,
  Surface,
  TextInput,
} from "@/designsystem";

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
    <div className="flex min-h-0 w-full flex-1 flex-col">
      {/* 顶栏：标题 + 新建文件夹 + 刷新 */}
      <DetailPanelHeader
        title={title}
        actions={
          <div className="flex items-center gap-mio-xs">
            <IconButton
              label="新建文件夹"
              size="sm"
              disabled={!listing.canCreate || creating || loading}
              onClick={() => {
                setCreateError(null);
                setShowNewFolder((v) => !v);
              }}
            >
              <AppIcons.Add className="h-mio-icon-sm w-mio-icon-sm" />
            </IconButton>
            <IconButton label="刷新目录" size="sm" disabled={loading} onClick={onRefresh}>
              <AppIcons.Refresh
                className={`h-mio-icon-sm w-mio-icon-sm ${loading ? "animate-spin" : ""}`}
              />
            </IconButton>
            {onClose && (
              <IconButton label="关闭" size="sm" onClick={onClose}>
                <AppIcons.Close className="h-mio-icon-sm w-mio-icon-sm" />
              </IconButton>
            )}
          </div>
        }
        className="min-h-mio-touch shrink-0 px-mio-base py-mio-compact"
      />

      {/* 中部统一滚动承载体：确保软键盘弹起或横屏短视口下，固定底栏「取消 / 创建」绝不被裁切出屏 */}
      <div className="flex min-h-0 flex-1 flex-col overflow-y-auto">
        {topContent && (
          <>
            <div className="shrink-0 px-mio-base py-mio-compact">{topContent}</div>
            <MenuDivider className="my-0" />
          </>
        )}

        {/* 快捷根目录胶囊 */}
        {roots.roots.length > 0 && (
          <>
            <div className="mio-scroll-hidden flex shrink-0 items-center gap-mio-xs overflow-x-auto px-mio-base py-mio-sm">
              {roots.roots.map((r) => {
                const active = listing.currentPath === r.path;
                return (
                  <ChoiceChip
                    key={r.id}
                    selected={active}
                    size="xs"
                    className="shrink-0"
                    onClick={() => onBrowse(r.path)}
                  >
                    {r.label}
                  </ChoiceChip>
                );
              })}
            </div>
            <MenuDivider className="my-0" />
          </>
        )}

        {/* 面包屑路径条 */}
        <Surface slot="dialogInset" radius="none" className="shrink-0">
          <div
            ref={breadcrumbRef}
            aria-label="当前路径"
            className="mio-scroll-hidden flex items-center gap-mio-xs overflow-x-auto px-mio-base py-mio-sm font-mono text-mio-xs text-[var(--mio-text-muted)]"
          >
            {crumbs.length === 0 ? (
              <span>{listing.currentPath || "/"}</span>
            ) : (
              crumbs.map((c, idx) => (
                <span key={c.path} className="flex shrink-0 items-center gap-mio-xs">
                  {idx > 0 && <AppIcons.ChevronRight className="h-3 w-3 opacity-50" />}
                  <Button
                    variant="ghost"
                    size="xs"
                    pressFeedback="pressable"
                    aria-current={idx === crumbs.length - 1 ? "location" : undefined}
                    onClick={() => onBrowse(c.path)}
                    className={`h-auto px-mio-xs py-mio-2xs font-mono text-mio-xs ${
                      idx === crumbs.length - 1
                        ? "font-semibold text-[var(--mio-text)]"
                        : "text-[var(--mio-text-muted)]"
                    }`}
                  >
                    {c.label}
                  </Button>
                </span>
              ))
            )}
          </div>
        </Surface>
        <MenuDivider className="my-0" />

        {/* 内联新建子文件夹条 */}
        {showNewFolder && (
          <>
            <Surface
              slot="dialogInset"
              radius="none"
              className="flex shrink-0 flex-col gap-mio-xs px-mio-base py-mio-sm"
            >
              <div className="flex items-center gap-mio-md">
                <TextInput
                  autoFocus
                  value={folderName}
                  onChange={(e) => {
                    setFolderName(e.target.value);
                    if (createError) setCreateError(null);
                  }}
                  onKeyDown={(e) => {
                    if (e.key === "Enter") void submitNewFolder();
                    if (e.key === "Escape") {
                      e.preventDefault();
                      setCreateError(null);
                      setShowNewFolder(false);
                    }
                  }}
                  placeholder="输入新文件夹名"
                  className="min-w-0 flex-1 py-mio-xs text-mio-sm"
                />
                <Button
                  variant="primary"
                  size="sm"
                  disabled={!folderName.trim() || creating}
                  onClick={() => void submitNewFolder()}
                >
                  创建
                </Button>
              </div>
              {createError && (
                <div role="alert" className="text-mio-xs text-[var(--mio-danger)]">
                  {createError}
                </div>
              )}
            </Surface>
            <MenuDivider className="my-0" />
          </>
        )}

        {/* 目录列表主体 */}
        <div className="min-h-[calc(var(--mio-touch-min)*3)] flex-1 overflow-y-auto px-mio-md py-mio-xs sm:max-h-[var(--mio-popover-max-h)]">
          {errorText ? (
            <div className="m-mio-sm flex items-center gap-mio-compact">
              <div className="min-w-0 flex-1">
                <StatusBanner error={errorText} />
              </div>
              <Button variant="danger" size="xs" pill onClick={onRefresh}>
                重试
              </Button>
            </div>
          ) : !loaded || loading ? (
            <div className="flex h-full items-center justify-center py-mio-2xl">
              <AppIcons.Loading className="h-mio-icon-lg w-mio-icon-lg animate-spin text-[var(--mio-accent)]" />
            </div>
          ) : (
            <div className="flex flex-col gap-mio-2xs">
              {listing.parentPath && (
                <ListRow
                  leading={
                    <AppIcons.ChevronLeft className="h-mio-icon-sm w-mio-icon-sm shrink-0 text-[var(--mio-text-muted)]" />
                  }
                  title={<span className="font-normal text-[var(--mio-text-muted)]">返回上级</span>}
                  onClick={() => onBrowse(listing.parentPath!)}
                />
              )}

              {listing.entries.length === 0 ? (
                <EmptyState className="py-mio-2xl" />
              ) : (
                listing.entries.map((entry) => (
                  <ListRow
                    key={entry.path}
                    leading={
                      entry.isDirectory ? (
                        <AppIcons.Workspace className="h-mio-icon-sm w-mio-icon-sm shrink-0 text-[var(--mio-accent)]" />
                      ) : (
                        <AppIcons.Code className="h-mio-icon-sm w-mio-icon-sm shrink-0 text-[var(--mio-text-muted)]" />
                      )
                    }
                    title={entry.name}
                    badge={
                      entry.hasProjectInstructions ? (
                        <Badge tone="accent" size="xs">
                          项目
                        </Badge>
                      ) : undefined
                    }
                    trailing={
                      entry.isDirectory ? (
                        <AppIcons.ChevronRight className="h-mio-icon-xs w-mio-icon-xs text-[var(--mio-text-muted)] opacity-60" />
                      ) : undefined
                    }
                    onClick={() => {
                      if (entry.isDirectory) onBrowse(entry.path);
                      else onOpenFile?.(entry);
                    }}
                  />
                ))
              )}
            </div>
          )}
        </div>
      </div>

      {footer && (
        <>
          <MenuDivider className="my-0" />
          <div className="shrink-0 px-mio-base py-mio-compact">{footer}</div>
        </>
      )}
    </div>
  );
}

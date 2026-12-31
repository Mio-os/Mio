import { useEffect, useRef, useState } from "react";
import type { Container } from "@/api/configTypes";
import { MioApiError } from "@/api/httpTransport";
import type { ContainerFileEntry, ContainerStats } from "@/api/runtimeTypes";
import {
  AppIcons,
  Button,
  ButtonLabel,
  ConfirmDialog,
  EmptyState,
  IconButton,
  ListRow,
  showToast,
  StatusBanner,
  TextArea,
  TextInput,
} from "@/designsystem";
import { formatBytes, validateContainerEntryName } from "@/shared";
import { useNodeStore } from "@/store/nodeStore";
import { useScopeRevision } from "@/store/pageCacheStore";

interface ContainerFilesPanelProps {
  container: Container;
  supportsContainer?: boolean | null;
  containerReady?: boolean;
}

function isNotFoundError(err: unknown): boolean {
  if (err instanceof MioApiError && err.status === 404) return true;
  const msg = err instanceof Error ? err.message : String(err);
  return /\bHTTP 404\b/i.test(msg);
}

function parentRelPath(p: string): string {
  const clean = p.replace(/^\/+|\/+$/g, "");
  if (!clean) return "";
  const idx = clean.lastIndexOf("/");
  return idx > 0 ? clean.slice(0, idx) : "";
}

/**
 * Linux 容器内联文件浏览器（零弹窗）：
 * 目录浏览、文本就地编辑保存、新建文件/文件夹、上传导入、删除、单文件下载与整库 ZIP 导出。
 */
export function ContainerFilesPanel({
  container,
  supportsContainer = null,
  containerReady = true,
}: ContainerFilesPanelProps) {
  const client = useNodeStore((s) => s.client);
  const scopeRev = useScopeRevision("containers");
  const awaitingContainer = supportsContainer === true && !containerReady;
  const [relPath, setRelPath] = useState("");
  const [entries, setEntries] = useState<ContainerFileEntry[]>([]);
  const [stats, setStats] = useState<ContainerStats | null>(null);
  const [loading, setLoading] = useState(false);
  const [busy, setBusy] = useState(false);

  const [creatingKind, setCreatingKind] = useState<null | "file" | "dir">(null);
  const [newEntryName, setNewEntryName] = useState("");
  const [editingFile, setEditingFile] = useState<{
    relPath: string;
    name: string;
    content: string;
  } | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<ContainerFileEntry | null>(null);
  const [error, setError] = useState<string | null>(null);
  const mountedRef = useRef(true);
  const activeContainerIdRef = useRef(container.id);
  activeContainerIdRef.current = container.id;
  const activeClientRef = useRef(client);
  activeClientRef.current = client;
  const loadSeqRef = useRef(0);
  const openSeqRef = useRef(0);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      loadSeqRef.current += 1;
      openSeqRef.current += 1;
    };
  }, []);

  function isCurrent(reqClient: typeof client, ctrId: string): boolean {
    return (
      mountedRef.current &&
      activeClientRef.current === reqClient &&
      activeContainerIdRef.current === ctrId
    );
  }

  async function loadDir(targetPath: string) {
    if (!client) return;
    const reqClient = client;
    const ctrId = container.id;
    const seq = ++loadSeqRef.current;
    if (awaitingContainer) {
      setEntries([]);
      setStats({ fileCount: 0, totalBytes: 0 });
      setRelPath("");
      setLoading(false);
      setError(null);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const [list, st] = await Promise.all([
        reqClient.listContainerFiles(ctrId, targetPath),
        reqClient.getContainerStats(ctrId),
      ]);
      if (!isCurrent(reqClient, ctrId) || loadSeqRef.current !== seq) return;
      setEntries(list);
      setStats(st);
      setRelPath(targetPath);
    } catch (e) {
      if (!isCurrent(reqClient, ctrId) || loadSeqRef.current !== seq) return;
      if (supportsContainer === true && targetPath === "" && isNotFoundError(e)) {
        setEntries([]);
        setStats({ fileCount: 0, totalBytes: 0 });
        setRelPath("");
        setError(null);
      } else {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, ctrId) && loadSeqRef.current === seq) {
        setLoading(false);
      }
    }
  }

  useEffect(() => {
    loadSeqRef.current += 1;
    openSeqRef.current += 1;
    setRelPath("");
    setEntries([]);
    setStats(null);
    setLoading(false);
    setEditingFile(null);
    setCreatingKind(null);
    setNewEntryName("");
    setDeleteTarget(null);
    setBusy(false);
    setError(null);
    if (!client) return;
    void loadDir("");
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [container.id, client, awaitingContainer]);

  useEffect(() => {
    if (scopeRev > 0 && !editingFile && !awaitingContainer) {
      void loadDir(relPath);
    }
  }, [scopeRev]);

  if (!client) return null;

  async function openEntry(entry: ContainerFileEntry) {
    if (!client || busy) return;
    if (entry.isDirectory) {
      await loadDir(entry.relPath);
      return;
    }
    const reqClient = client;
    const ctrId = container.id;
    const seq = ++openSeqRef.current;
    setBusy(true);
    setError(null);
    try {
      const res = await reqClient.readContainerFileText(ctrId, entry.relPath);
      if (!isCurrent(reqClient, ctrId) || openSeqRef.current !== seq) return;
      if (res.binary) {
        const blob = await reqClient.fetchContainerFileRaw(ctrId, entry.relPath);
        if (!isCurrent(reqClient, ctrId) || openSeqRef.current !== seq) return;
        const url = URL.createObjectURL(blob);
        const a = document.createElement("a");
        a.href = url;
        a.download = entry.name;
        a.click();
        window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
        showToast(`已下载二进制文件：${entry.name}`, "info");
      } else {
        setEditingFile({ relPath: entry.relPath, name: entry.name, content: res.text });
      }
    } catch (e) {
      if (isCurrent(reqClient, ctrId) && openSeqRef.current === seq) {
        setError(e instanceof Error ? e.message : String(e));
      }
    } finally {
      if (isCurrent(reqClient, ctrId) && openSeqRef.current === seq) {
        setBusy(false);
      }
    }
  }

  async function handleSaveFile() {
    if (!client || !editingFile || busy) return;
    const reqClient = client;
    const ctrId = container.id;
    const targetFile = editingFile;
    const targetDir = relPath;
    setBusy(true);
    setError(null);
    try {
      const ok = await reqClient.writeContainerFileText(ctrId, targetFile.relPath, targetFile.content);
      if (!isCurrent(reqClient, ctrId)) return;
      if (!ok) {
        setError(`保存「${targetFile.name}」失败`);
        return;
      }
      showToast(`已保存 ${targetFile.name}`, "success");
      setEditingFile(null);
      await loadDir(targetDir);
    } catch (e) {
      if (isCurrent(reqClient, ctrId)) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (isCurrent(reqClient, ctrId)) setBusy(false);
    }
  }

  async function handleCreateEntry() {
    if (!client || !creatingKind || busy) return;
    const validationErr = validateContainerEntryName(newEntryName, creatingKind);
    if (validationErr) {
      setError(validationErr);
      return;
    }
    const reqClient = client;
    const ctrId = container.id;
    const targetDir = relPath;
    const cleanName = newEntryName.trim();
    const kind = creatingKind;
    setBusy(true);
    setError(null);
    try {
      const ok = await reqClient.createContainerEntry(
        ctrId,
        targetDir,
        cleanName,
        kind === "dir",
      );
      if (!isCurrent(reqClient, ctrId)) return;
      if (!ok) {
        setError(
          kind === "dir"
            ? `创建文件夹失败：「${cleanName}」可能已存在或路径非法`
            : `创建文件失败：「${cleanName}」可能已存在或路径非法`,
        );
        return;
      }
      setCreatingKind(null);
      setNewEntryName("");
      await loadDir(targetDir);
    } catch (e) {
      if (isCurrent(reqClient, ctrId)) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (isCurrent(reqClient, ctrId)) setBusy(false);
    }
  }

  async function handleImportFile(file: File) {
    if (!client || busy) return;
    const MAX_CONTAINER_IMPORT_BYTES = 20 * 1024 * 1024;
    if (file.size > MAX_CONTAINER_IMPORT_BYTES) {
      setError(`导入文件超过 20 MiB 上限：${file.name}`);
      return;
    }
    const reqClient = client;
    const ctrId = container.id;
    const targetDir = relPath;
    setBusy(true);
    setError(null);
    try {
      const buf = await file.arrayBuffer();
      if (!isCurrent(reqClient, ctrId)) return;
      const bytes = new Uint8Array(buf);
      const chunks: string[] = [];
      for (let i = 0; i < bytes.length; i += 0x8000) {
        chunks.push(String.fromCharCode(...bytes.subarray(i, i + 0x8000)));
      }
      const saved = await reqClient.importContainerFile(ctrId, targetDir, file.name, btoa(chunks.join("")));
      if (!isCurrent(reqClient, ctrId)) return;
      if (!saved) {
        setError(`导入「${file.name}」失败`);
        return;
      }
      showToast(`已导入 ${file.name}`, "success");
      await loadDir(targetDir);
    } catch (e) {
      if (isCurrent(reqClient, ctrId)) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (isCurrent(reqClient, ctrId)) setBusy(false);
    }
  }

  async function handleExportZip() {
    if (!client || busy) return;
    const reqClient = client;
    const ctrId = container.id;
    setBusy(true);
    setError(null);
    try {
      const blob = await reqClient.exportContainerZip(ctrId);
      if (!isCurrent(reqClient, ctrId)) return;
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = `${container.name || container.id}.zip`;
      a.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
      showToast(`已导出 ZIP（${formatBytes(blob.size)}）`, "success");
    } catch (e) {
      if (isCurrent(reqClient, ctrId)) setError(e instanceof Error ? e.message : String(e));
    } finally {
      if (isCurrent(reqClient, ctrId)) setBusy(false);
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 px-3 py-2">
        <div className="min-w-0 truncate font-mono text-mio-xs text-[var(--mio-text-muted)]">
          /{relPath}
          {stats ? ` · ${stats.fileCount} 文件 · ${formatBytes(stats.totalBytes)}` : ""}
        </div>
        <div className="flex shrink-0 items-center gap-1.5">
          <Button
            disabled={busy || awaitingContainer}
            onClick={() => void handleExportZip()}
            variant="secondary"
          >
            导出 ZIP
          </Button>
          <IconButton label="刷新" size="sm" onClick={() => void loadDir(relPath)}>
            <AppIcons.Refresh className={`h-3.5 w-3.5 ${loading ? "animate-spin" : ""}`} />
          </IconButton>
        </div>
      </div>

      <StatusBanner error={error} notice={null} onDismiss={() => setError(null)} />

      {editingFile ? (
        <div className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex min-w-0 flex-1 items-center gap-2">
              <IconButton label="返回目录" size="sm" onClick={() => setEditingFile(null)}>
                <AppIcons.ChevronLeft className="h-4 w-4" />
              </IconButton>
              <span className="min-w-0 truncate font-mono text-mio-sm font-medium text-[var(--mio-text)]">
                {editingFile.relPath}
              </span>
            </div>
            <div className="flex shrink-0 items-center gap-2">
              <Button onClick={() => setEditingFile(null)} variant="secondary">
                取消
              </Button>
              <Button
                disabled={busy}
                onClick={() => void handleSaveFile()}
                variant="primary"
              >
                {busy ? "保存中…" : "保存文件"}
              </Button>
            </div>
          </div>
          <TextArea
            rows={14}
            value={editingFile.content}
            onChange={(e) => setEditingFile({ ...editingFile, content: e.target.value })}
            mono className="text-mio-sm leading-relaxed"
          />
        </div>
      ) : (
        <>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-1.5">
              {relPath && (
                <Button
                  onClick={() => void loadDir(parentRelPath(relPath))}
                  variant="secondary"
                >
                  上级目录
                </Button>
              )}
            </div>
            {!awaitingContainer && (
              <div className="flex flex-wrap items-center gap-1.5">
                <Button
                  onClick={() => {
                    setError(null);
                    setCreatingKind("file");
                    setNewEntryName("");
                  }}
                  variant="secondary"
                >
                  + 文件
                </Button>
                <Button
                  onClick={() => {
                    setError(null);
                    setCreatingKind("dir");
                    setNewEntryName("");
                  }}
                  variant="secondary"
                >
                  + 文件夹
                </Button>
                <ButtonLabel variant="secondary">
                  <span>导入文件</span>
                  <input
                    type="file"
                    className="hidden"
                    onChange={(e) => {
                      const f = e.target.files?.[0];
                      if (f) void handleImportFile(f);
                      e.target.value = "";
                    }}
                  />
                </ButtonLabel>
              </div>
            )}
          </div>

          {creatingKind && (
            <div className="flex items-center gap-2 rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70 p-2.5">
              <TextInput
                autoFocus
                value={newEntryName}
                onChange={(e) => setNewEntryName(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && void handleCreateEntry()}
                placeholder={
                  creatingKind === "dir" ? "输入新文件夹名…" : "输入新文件名（如 script.py）…"
                }
                className="flex-1"
              />
              <Button
                disabled={busy || !newEntryName.trim()}
                onClick={() => void handleCreateEntry()}
                variant="primary"
              >
                创建
              </Button>
              <IconButton
                label="取消"
                size="sm"
                onClick={() => {
                  setCreatingKind(null);
                  setError(null);
                }}
              >
                <AppIcons.Close className="h-3.5 w-3.5" />
              </IconButton>
            </div>
          )}

          {entries.length === 0 ? (
            <EmptyState label="暂无" className="py-8" />
          ) : (
            <div className="divide-y-mio-hairline divide-[var(--mio-border)]/60 overflow-hidden rounded-mio-md border-mio-hairline border-[var(--mio-border)]/70">
              {entries.map((entry) => (
                <ListRow
                  key={entry.relPath}
                  appearance="grouped"
                  stopTrailingPropagation
                  onClick={() => void openEntry(entry)}
                  leading={
                    entry.isDirectory ? (
                      <AppIcons.Workspace className="h-4 w-4 shrink-0 text-[var(--mio-accent)]" />
                    ) : (
                      <AppIcons.Code className="h-4 w-4 shrink-0 text-[var(--mio-text-muted)]" />
                    )
                  }
                  title={<span className="font-mono">{entry.name}</span>}
                  badge={
                    !entry.isDirectory ? (
                      <span className="font-mono text-mio-xs text-[var(--mio-text-muted)]">
                        {formatBytes(entry.sizeBytes)}
                      </span>
                    ) : undefined
                  }
                  trailing={
                    <IconButton
                      label="删除"
                      size="sm"
                      danger
                      disabled={busy}
                      onClick={() => setDeleteTarget(entry)}
                    >
                      <AppIcons.Delete className="h-3.5 w-3.5" />
                    </IconButton>
                  }
                  className="px-3 py-2 text-mio-sm"
                />
              ))}
            </div>
          )}
        </>
      )}

      <ConfirmDialog
        open={deleteTarget !== null}
        title={deleteTarget?.isDirectory ? "删除容器文件夹？" : "删除容器文件？"}
        description={
          deleteTarget ? `确定永久删除「${deleteTarget.relPath}」？此操作不可撤销。` : undefined
        }
        confirmLabel="删除"
        danger
        busy={busy}
        onClose={() => setDeleteTarget(null)}
        onConfirm={async () => {
          if (!client || !deleteTarget) return;
          const reqClient = client;
          const ctrId = container.id;
          const targetDir = relPath;
          const target = deleteTarget;
          setBusy(true);
          setError(null);
          try {
            const ok = await reqClient.deleteContainerFile(ctrId, target.relPath);
            if (!ok) throw new Error(`删除「${target.relPath}」失败`);
          } catch (e) {
            if (isCurrent(reqClient, ctrId)) {
              setBusy(false);
              throw e;
            }
            return;
          }
          if (!isCurrent(reqClient, ctrId)) return;
          setDeleteTarget(null);
          try {
            await loadDir(targetDir);
          } finally {
            if (isCurrent(reqClient, ctrId)) setBusy(false);
          }
        }}
      />
    </div>
  );
}
